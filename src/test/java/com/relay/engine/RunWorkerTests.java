package com.relay.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.relay.ApiTestSupport;
import com.relay.run.Run;
import com.relay.run.RunRepository;
import com.relay.run.RunStatus;
import com.relay.run.RunTrigger;
import com.relay.run.Step;
import com.relay.run.StepRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class RunWorkerTests extends ApiTestSupport {

    @Autowired
    RunWorker worker;

    @Autowired
    RunRepository runs;

    @Autowired
    StepRepository steps;

    @Autowired
    JdbcClient jdbc;

    /** Start each test with an empty queue (other test classes leave queued runs behind) and a clean world. */
    @BeforeEach
    void quietStart() {
        worker.drain();
        WORLD.reset();
    }

    /** Queues a run of an inline definition (validation is the API's job, not the engine's). */
    private Run queue(String definition, String input) {
        return runs.save(Run.queued("wf_runaway", RunTrigger.MANUAL,
                jsonMapper.readTree(input), jsonMapper.readTree(definition)));
    }

    private Run reload(Run run) {
        return runs.findById(run.getId()).orElseThrow();
    }

    private List<Step> stepsOf(Run run) {
        return steps.findByRunIdOrderBySequence(run.getId());
    }

    private static final String NOTIFY_ONLY = """
            {"id": "wf_t", "entry": "hello", "nodes": [
              {"id": "hello", "type": "notify",
               "params": {"channel": "chat", "to": "#ops", "message": "hi {{trigger.body.name}}"}, "next": null}]}
            """;

    @Test
    void runsToSuccessAndRecordsTheStep() {
        Run run = queue(NOTIFY_ONLY, "{\"name\": \"Maya\"}");

        worker.drain();

        Run done = reload(run);
        assertThat(done.getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(done.getStartedAt()).isNotNull();
        assertThat(done.getFinishedAt()).isNotNull();
        Step step = stepsOf(run).getFirst();
        assertThat(step.getStatus()).isEqualTo(Step.Status.SUCCEEDED);
        assertThat(step.getInput().get("message").asString()).isEqualTo("hi Maya");
        assertThat(step.getOutput().get("delivered").asBoolean()).isTrue();
        assertThat(WORLD.effects("/chat/message")).singleElement()
                .satisfies(r -> assertThat(r.idempotencyKey()).isEqualTo(run.getId() + ":hello:1"));
    }

    @Test
    void conditionPicksTheBranchAndLaterNodesSeeEarlierOutputs() {
        Run run = queue("""
                {"id": "wf_t", "entry": "is_large", "nodes": [
                  {"id": "is_large", "type": "condition",
                   "params": {"left": "{{trigger.body.amount_usd}}", "op": "greater_than", "right": "100"},
                   "on_true": "big", "on_false": "small"},
                  {"id": "big", "type": "notify", "params": {"channel": "chat", "to": "#big", "message": "big"}, "next": null},
                  {"id": "small", "type": "notify",
                   "params": {"channel": "chat", "to": "#small", "message": "large? {{nodes.is_large.output.result}}"}, "next": null}]}
                """, "{\"amount_usd\": 40}");

        worker.drain();

        assertThat(reload(run).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(stepsOf(run)).extracting(Step::getNodeId).containsExactly("is_large", "small");
        assertThat(stepsOf(run).get(1).getInput().get("message").asString()).isEqualTo("large? false");
    }

    @Test
    void stepCapStopsALoopWithAReasonNamingTheCap() {
        Run run = queue("""
                {"id": "wf_t", "entry": "check", "limits": {"max_steps": 5}, "nodes": [
                  {"id": "check", "type": "condition", "params": {"left": "a", "op": "equals", "right": "b"},
                   "on_true": "done", "on_false": "hold"},
                  {"id": "hold", "type": "delay", "params": {"seconds": 0}, "next": "check"},
                  {"id": "done", "type": "notify", "params": {"channel": "chat", "to": "#ops", "message": "x"}, "next": null}]}
                """, "{}");

        worker.drain();

        Run failed = reload(run);
        assertThat(failed.getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(failed.getErrorCode()).isEqualTo("step_cap_exceeded");
        assertThat(failed.getErrorMessage()).contains("max_steps (5)");
        assertThat(stepsOf(run)).hasSize(5);
    }

    @Test
    void transientFailuresAreRetriedWithTheSameKey() {
        WORLD.failNext(2);
        Run run = queue(NOTIFY_ONLY, "{\"name\": \"A\"}");

        worker.drain();

        assertThat(reload(run).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(stepsOf(run).getFirst().getAttempts()).isEqualTo(3);
        assertThat(WORLD.requests()).hasSize(3)
                .allSatisfy(r -> assertThat(r.idempotencyKey()).isEqualTo(run.getId() + ":hello:1"));
    }

    @Test
    void runFailsWhenRetriesAreExhausted() {
        WORLD.failNext(10);
        Run run = queue(NOTIFY_ONLY, "{\"name\": \"A\"}");

        worker.drain();

        Run failed = reload(run);
        assertThat(failed.getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(failed.getErrorCode()).isEqualTo("http_503");
        assertThat(stepsOf(run).getFirst().getAttempts()).isEqualTo(RunEngine.MAX_ATTEMPTS);
    }

    @Test
    void missingTemplateValueFailsTheRunWithoutCallingOut() {
        Run run = queue(NOTIFY_ONLY, "{}");

        worker.drain();

        assertThat(reload(run).getErrorCode()).isEqualTo("template_unresolved");
        assertThat(WORLD.requests()).isEmpty();
    }

    @Test
    void delayParksTheRunInTheDatabaseAndResumesWhenDue() {
        Run run = queue("""
                {"id": "wf_t", "entry": "wait", "nodes": [
                  {"id": "wait", "type": "delay", "params": {"seconds": 3600}, "next": "after"},
                  {"id": "after", "type": "notify", "params": {"channel": "chat", "to": "#ops", "message": "x"}, "next": null}]}
                """, "{}");

        worker.drain();

        Run parked = reload(run);
        assertThat(parked.getStatus()).isEqualTo(RunStatus.RUNNING);
        assertThat(parked.getCurrentNodeId()).isEqualTo("after");
        assertThat(parked.getNextRunAt()).isAfter(Instant.now().plusSeconds(3500));
        assertThat(WORLD.requests()).isEmpty();

        // time passes (or the worker restarts): the timer lives in the row, not in memory
        jdbc.sql("update runs set next_run_at = now() where id = ?").param(run.getId()).update();
        worker.drain();

        assertThat(reload(run).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
    }

    @Test
    void crashAfterTheSideEffectDoesNotRepeatIt() {
        // a worker claimed the run, wrote the step row, sent the message... and died before saving
        Run run = queue(NOTIFY_ONLY, "{\"name\": \"A\"}");
        Step started = steps.save(Step.start(run.getId(), 1, "hello", "notify"));
        jdbc.sql("""
                update runs set status = 'RUNNING', lease_owner = 'dead-worker',
                                lease_until = now() - interval '1 second' where id = ?""")
                .param(run.getId()).update();
        WORLD.send("/chat/message", started.getIdempotencyKey());

        worker.drain(); // the lease has expired, so another worker takes over

        assertThat(reload(run).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(WORLD.effects("/chat/message")).hasSize(1); // the resend was a replay, not a second message
        assertThat(stepsOf(run)).singleElement()
                .satisfies(s -> assertThat(s.getStatus()).isEqualTo(Step.Status.SUCCEEDED));
    }

    @Test
    void runHeldByALiveWorkerIsLeftAlone() {
        Run run = queue(NOTIFY_ONLY, "{\"name\": \"A\"}");
        jdbc.sql("""
                update runs set status = 'RUNNING', lease_owner = 'other-worker',
                                lease_until = now() + interval '1 minute' where id = ?""")
                .param(run.getId()).update();

        worker.drain();

        assertThat(reload(run).getStatus()).isEqualTo(RunStatus.RUNNING);
        assertThat(WORLD.requests()).isEmpty();
    }

    @Test
    void concurrentClaimsNeverHandOutTheSameRun() throws Exception {
        List<String> queued = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            queued.add(queue(NOTIFY_ONLY, "{\"name\": \"A\"}").getId());
        }

        List<Future<List<String>>> claims = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(4)) {
            for (int i = 0; i < 4; i++) {
                claims.add(pool.submit((Callable<List<String>>) () -> worker.claim(15)));
            }
        }
        List<String> all = new ArrayList<>();
        for (Future<List<String>> claim : claims) {
            all.addAll(claim.get());
        }

        assertThat(new HashSet<>(all)).hasSameSizeAs(all); // no run claimed twice
        assertThat(all).containsExactlyInAnyOrderElementsOf(queued); // and none left behind (4 x 15 >= 40)

        // release the claims and finish the runs so later tests start clean
        jdbc.sql("update runs set lease_until = null where id in (:ids)").param("ids", all).update();
        worker.drain();
    }

    @Test
    void apiShowsTheTraceAndTheStopReason() {
        String id = "wf_loop_" + UUID.randomUUID().toString().substring(0, 8);
        post("/workflows", """
                {"id": "%s", "name": "Loop", "trigger": {"type": "manual"}, "entry": "ping",
                 "limits": {"max_steps": 3},
                 "nodes": [{"id": "ping", "type": "notify",
                             "params": {"channel": "chat", "to": "#ops", "message": "ping"}, "next": "ping"}]}
                """.formatted(id));
        post("/workflows/" + id + "/publish", "");
        String runId = json(post("/workflows/" + id + "/trigger", "{}")).get("run_id").asString();

        worker.drain();

        var run = json(get("/runs/" + runId));
        assertThat(run.get("status").asString()).isEqualTo("failed");
        assertThat(run.at("/error/code").asString()).isEqualTo("step_cap_exceeded");
        assertThat(run.at("/error/message").asString()).contains("max_steps (3)");
        assertThat(run.get("steps_executed").asInt()).isEqualTo(3);
        assertThat(run.get("steps")).hasSize(3).allSatisfy(step -> {
            assertThat(step.get("node_id").asString()).isEqualTo("ping");
            assertThat(step.get("status").asString()).isEqualTo("succeeded");
        });
        // each loop pass is a new effect, so each gets its own key
        assertThat(run.at("/steps/2/idempotency_key").asString()).isEqualTo(runId + ":ping:3");
        assertThat(WORLD.effects("/chat/message")).hasSize(3);
    }
}
