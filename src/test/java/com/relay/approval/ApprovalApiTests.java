package com.relay.approval;

import static org.assertj.core.api.Assertions.assertThat;

import com.relay.ApiTestSupport;
import com.relay.engine.RunWorker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;

class ApprovalApiTests extends ApiTestSupport {

    @Autowired
    RunWorker worker;

    @BeforeEach
    void quietStart() {
        worker.drain();
        WORLD.reset();
    }

    /** A large expense via the webhook, run until it pauses at finance_gate. Returns the run id. */
    private String largeExpenseWaitingForApproval() {
        var result = mvc.post().uri("/hooks/wf_expense_approval")
                .header("X-Relay-Secret", "whsec_expense_774")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"employee_email": "dev1@example.com", "amount_usd": 250, "description": "Conference ticket"}""")
                .exchange();
        String runId = json(result).get("run_id").asString();
        worker.drain();
        return runId;
    }

    private JsonNode run(String runId) {
        return json(get("/runs/" + runId));
    }

    private JsonNode pendingFor(String runId) {
        for (JsonNode approval : json(get("/approvals?status=pending"))) {
            if (approval.get("run_id").asString().equals(runId)) {
                return approval;
            }
        }
        return null;
    }

    @Test
    void approvalNodePausesTheRunAndListsAPendingApproval() {
        String runId = largeExpenseWaitingForApproval();

        JsonNode run = run(runId);
        assertThat(run.get("status").asString()).isEqualTo("waiting_approval");
        JsonNode gate = run.at("/steps/1");
        assertThat(gate.get("node_id").asString()).isEqualTo("finance_gate");
        assertThat(gate.get("status").asString()).isEqualTo("waiting");

        JsonNode approval = pendingFor(runId);
        assertThat(approval).isNotNull();
        assertThat(approval.get("id").asString()).isEqualTo(gate.get("approval_id").asString());
        assertThat(approval.get("message").asString())
                .isEqualTo("Expense of $250 from dev1@example.com: Conference ticket");
        assertThat(WORLD.requests()).isEmpty(); // nothing past the gate ran
    }

    @Test
    void approvingResumesTheRunAndRecordsTheDecision() {
        String runId = largeExpenseWaitingForApproval();
        String approvalId = pendingFor(runId).get("id").asString();

        assertThat(post("/approvals/" + approvalId + "/approve", """
                {"decided_by": "finance@example.com"}"""))
                .hasStatusOk()
                .bodyJson().extractingPath("$.status").isEqualTo("approved");
        worker.drain();

        JsonNode run = run(runId);
        assertThat(run.get("status").asString()).isEqualTo("succeeded");
        assertThat(run.at("/steps/1/status").asString()).isEqualTo("succeeded");
        assertThat(run.at("/steps/1/output/decision").asString()).isEqualTo("approved");
        assertThat(run.at("/steps/1/output/decided_by").asString()).isEqualTo("finance@example.com");
        assertThat(run.at("/steps/2/node_id").asString()).isEqualTo("approved_notice");
        assertThat(WORLD.effects("/email/send")).hasSize(1);
        assertThat(pendingFor(runId)).isNull();
    }

    @Test
    void rejectingCancelsTheRunWithTheDecisionRecorded() {
        String runId = largeExpenseWaitingForApproval();
        String approvalId = pendingFor(runId).get("id").asString();

        assertThat(post("/approvals/" + approvalId + "/reject", "")).hasStatusOk();
        worker.drain();

        JsonNode run = run(runId);
        assertThat(run.get("status").asString()).isEqualTo("cancelled");
        assertThat(run.at("/error/code").asString()).isEqualTo("approval_rejected");
        assertThat(run.at("/steps/1/output/decided_by").asString()).isEqualTo(ApprovalController.DEFAULT_DECIDER);
        assertThat(run.get("steps")).hasSize(2); // approved_notice never ran
        assertThat(WORLD.requests()).isEmpty();
    }

    @Test
    void decidingTwiceIsAConflict() {
        String approvalId = pendingFor(largeExpenseWaitingForApproval()).get("id").asString();
        post("/approvals/" + approvalId + "/approve", "");

        assertThat(post("/approvals/" + approvalId + "/reject", ""))
                .hasStatus(HttpStatus.CONFLICT)
                .bodyJson().extractingPath("$.error.code").isEqualTo("approval_already_decided");
    }

    @Test
    void unknownApprovalAndBadStatusFilter() {
        assertThat(post("/approvals/apr_nope/approve", "")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(get("/approvals?status=maybe")).hasStatus(HttpStatus.BAD_REQUEST);
    }
}
