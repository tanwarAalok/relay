package com.relay.run;

import static org.assertj.core.api.Assertions.assertThat;

import com.relay.ApiTestSupport;
import com.relay.engine.RunWorker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

class RunCancelTests extends ApiTestSupport {

    @Autowired
    RunWorker worker;

    @Autowired
    RunRepository runs;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void quietStart() {
        worker.drain();
        WORLD.reset();
    }

    private static final String TWO_NOTIFIES = """
            {"id": "wf_t", "entry": "first", "nodes": [
              {"id": "first", "type": "notify", "params": {"channel": "chat", "to": "#a", "message": "1"}, "next": "second"},
              {"id": "second", "type": "notify", "params": {"channel": "chat", "to": "#a", "message": "2"}, "next": null}]}
            """;

    private String queue(String definition) {
        return runs.save(Run.queued("wf_runaway", RunTrigger.MANUAL, jsonMapper.readTree("{}"),
                jsonMapper.readTree(definition))).getId();
    }

    private JsonNode run(String runId) {
        return json(get("/runs/" + runId));
    }

    @Test
    void queuedRunIsCancelledWithoutExecutingAnything() {
        String runId = queue(TWO_NOTIFIES);

        assertThat(post("/runs/" + runId + "/cancel", "")).hasStatusOk()
                .bodyJson().extractingPath("$.status").isEqualTo("cancelled");
        worker.drain();

        JsonNode run = run(runId);
        assertThat(run.get("status").asString()).isEqualTo("cancelled");
        assertThat(run.at("/error/code").asString()).isEqualTo("cancelled");
        assertThat(run.get("steps")).isEmpty();
        assertThat(WORLD.requests()).isEmpty();
    }

    @Test
    void waitingRunIsCancelledAndItsApprovalClosed() {
        var hook = mvc.post().uri("/hooks/wf_expense_approval").header("X-Relay-Secret", "whsec_expense_774")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"employee_email\": \"a@example.com\", \"amount_usd\": 500, \"description\": \"Laptop\"}")
                .exchange();
        String runId = json(hook).get("run_id").asString();
        worker.drain();
        String approvalId = run(runId).at("/steps/1/approval_id").asString();

        assertThat(post("/runs/" + runId + "/cancel", "")).hasStatusOk();

        assertThat(run(runId).get("status").asString()).isEqualTo("cancelled");
        assertThat(json(get("/approvals/" + approvalId)).get("status").asString()).isEqualTo("closed");
        assertThat(post("/approvals/" + approvalId + "/approve", "")).hasStatus(HttpStatus.CONFLICT);
    }

    @Test
    void runParkedInADelayIsCancelledAtOnce() {
        String runId = queue("""
                {"id": "wf_t", "entry": "wait", "nodes": [
                  {"id": "wait", "type": "delay", "params": {"seconds": 3600}, "next": "after"},
                  {"id": "after", "type": "notify", "params": {"channel": "chat", "to": "#a", "message": "x"}, "next": null}]}
                """);
        worker.drain();

        assertThat(post("/runs/" + runId + "/cancel", "")).hasStatusOk();
        jdbc.sql("update runs set next_run_at = now() where id = ?").param(runId).update();
        worker.drain();

        assertThat(run(runId).get("status").asString()).isEqualTo("cancelled");
        assertThat(WORLD.requests()).isEmpty();
    }

    @Test
    void runAWorkerHoldsStopsBeforeItsNextNode() {
        // a worker is executing the run: it has finished 'first' and holds a live lease
        String runId = queue(TWO_NOTIFIES);
        jdbc.sql("""
                update runs set status = 'RUNNING', current_node_id = 'second', steps_executed = 1,
                                lease_owner = 'busy-worker', lease_until = now() + interval '1 minute'
                 where id = ?""").param(runId).update();

        assertThat(post("/runs/" + runId + "/cancel", "")).hasStatus(HttpStatus.ACCEPTED)
                .bodyJson().extractingPath("$.cancel_requested").isEqualTo(true);
        assertThat(run(runId).get("status").asString()).isEqualTo("running");

        // the engine reaches its next between-steps check (here: after the lease passes to us)
        jdbc.sql("update runs set lease_until = now() - interval '1 second' where id = ?").param(runId).update();
        worker.drain();

        assertThat(run(runId).get("status").asString()).isEqualTo("cancelled");
        assertThat(WORLD.requests()).isEmpty(); // 'second' never ran
    }

    @Test
    void finishedRunCannotBeCancelled() {
        String runId = queue(TWO_NOTIFIES);
        worker.drain();

        assertThat(post("/runs/" + runId + "/cancel", ""))
                .hasStatus(HttpStatus.CONFLICT)
                .bodyJson().extractingPath("$.error.code").isEqualTo("run_already_finished");
        assertThat(post("/runs/run_nope/cancel", "")).hasStatus(HttpStatus.NOT_FOUND);
    }
}
