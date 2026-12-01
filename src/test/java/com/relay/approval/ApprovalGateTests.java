package com.relay.approval;

import static org.assertj.core.api.Assertions.assertThat;

import com.relay.ApiTestSupport;
import com.relay.engine.RunWorker;
import com.relay.run.Run;
import com.relay.run.RunRepository;
import com.relay.run.RunStatus;
import com.relay.run.RunTrigger;
import com.relay.run.Step;
import com.relay.run.StepRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** order_action is sensitive (requires_approval): the engine runs it only after an approval. */
class ApprovalGateTests extends ApiTestSupport {

    @Autowired
    RunWorker worker;

    @Autowired
    RunRepository runs;

    @Autowired
    StepRepository steps;

    @Autowired
    ApprovalRepository approvals;

    @BeforeEach
    void quietStart() {
        worker.drain();
        WORLD.reset();
    }

    private Run queue(String definition) {
        return runs.save(Run.queued("wf_runaway", RunTrigger.MANUAL,
                jsonMapper.readTree("{\"order_id\": \"ord_2002\"}"), jsonMapper.readTree(definition)));
    }

    private Run reload(Run run) {
        return runs.findById(run.getId()).orElseThrow();
    }

    private static final String REFUND = """
            {"id": "refund", "type": "order_action",
             "params": {"action": "refund", "order_id": "{{trigger.body.order_id}}"}, "next": null}""";

    @Test
    void sensitiveNodeWithoutAnApprovalNeverRuns() {
        // a definition that skips the approval (validation doesn't forbid it; the engine does)
        Run run = queue("""
                {"id": "wf_t", "entry": "refund", "nodes": [%s]}""".formatted(REFUND));

        worker.drain();

        Run failed = reload(run);
        assertThat(failed.getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(failed.getErrorCode()).isEqualTo("approval_required");
        assertThat(steps.findByRunIdOrderBySequence(run.getId())).singleElement()
                .satisfies(s -> assertThat(s.getStatus()).isEqualTo(Step.Status.FAILED));
        assertThat(WORLD.requests()).isEmpty();
    }

    @Test
    void sensitiveNodeRunsOnceAfterApproval() {
        Run run = queue("""
                {"id": "wf_t", "entry": "gate", "nodes": [
                  {"id": "gate", "type": "approval", "params": {"message": "Refund {{trigger.body.order_id}}?"}, "next": "refund"},
                  %s]}""".formatted(REFUND));
        worker.drain();
        Approval pending = approvals.findByRunIdAndStatus(run.getId(), Approval.Status.PENDING).orElseThrow();
        assertThat(pending.getMessage()).isEqualTo("Refund ord_2002?");
        assertThat(WORLD.requests()).isEmpty();

        post("/approvals/" + pending.getId() + "/approve", "");
        worker.drain();

        assertThat(reload(run).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(WORLD.effects("/orders/ord_2002/refund")).singleElement()
                .satisfies(r -> assertThat(r.idempotencyKey()).isEqualTo(run.getId() + ":refund:2"));
    }

    @Test
    void rejectedApprovalDoesNotOpenTheGate() {
        Run run = queue("""
                {"id": "wf_t", "entry": "gate", "nodes": [
                  {"id": "gate", "type": "approval", "params": {"message": "Refund?"}, "next": "refund"},
                  %s]}""".formatted(REFUND));
        worker.drain();
        Approval pending = approvals.findByRunIdAndStatus(run.getId(), Approval.Status.PENDING).orElseThrow();

        post("/approvals/" + pending.getId() + "/reject", "");
        worker.drain();

        assertThat(reload(run).getStatus()).isEqualTo(RunStatus.CANCELLED);
        assertThat(WORLD.requests()).isEmpty();
    }
}
