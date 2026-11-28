package com.relay.run;

import static org.assertj.core.api.Assertions.assertThat;

import com.relay.ApiTestSupport;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

class RunApiTests extends ApiTestSupport {

    private static String workflow(String id, String message) {
        return """
                {"id": "%s", "name": "Test", "trigger": {"type": "manual"}, "entry": "hello",
                 "nodes": [{"id": "hello", "type": "notify",
                            "params": {"channel": "chat", "to": "#ops", "message": "%s"}, "next": null}]}
                """.formatted(id, message);
    }

    private String publishedWorkflow(String message) {
        String id = "wf_run_" + UUID.randomUUID().toString().substring(0, 8);
        post("/workflows", workflow(id, message));
        post("/workflows/" + id + "/publish", "");
        return id;
    }

    /** Triggers manually and returns the run id. */
    private String trigger(String workflowId, String body) {
        var result = post("/workflows/" + workflowId + "/trigger", body);
        assertThat(result).hasStatus(HttpStatus.ACCEPTED);
        return json(result).get("run_id").asString();
    }

    private JsonNode getRun(String runId) {
        var result = get("/runs/" + runId);
        assertThat(result).hasStatusOk();
        return json(result);
    }

    @Test
    void manualTriggerQueuesARunWithItsInput() {
        String workflowId = publishedWorkflow("hi");

        assertThat(post("/workflows/" + workflowId + "/trigger", """
                {"input": {"order_id": "ord_1"}}"""))
                .hasStatus(HttpStatus.ACCEPTED)
                .bodyJson()
                .satisfies(json -> {
                    assertThat(json).extractingPath("$.run_id").asString().startsWith("run_");
                    assertThat(json).extractingPath("$.status").isEqualTo("queued");
                });

        String runId = trigger(workflowId, """
                {"input": {"order_id": "ord_1"}}""");
        JsonNode run = getRun(runId);
        assertThat(run.get("workflow_id").asString()).isEqualTo(workflowId);
        assertThat(run.get("status").asString()).isEqualTo("queued");
        assertThat(run.get("trigger").asString()).isEqualTo("manual");
        assertThat(run.at("/input/order_id").asString()).isEqualTo("ord_1");
    }

    @Test
    void missingInputDefaultsToAnEmptyObject() {
        String runId = trigger(publishedWorkflow("hi"), "");

        assertThat(getRun(runId).get("input").isObject()).isTrue();
        assertThat(getRun(runId).get("input").isEmpty()).isTrue();
    }

    @Test
    void runKeepsItsSnapshotWhenTheWorkflowIsRepublished() {
        String workflowId = publishedWorkflow("v1");
        String runId = trigger(workflowId, "{\"input\": {}}");

        put("/workflows/" + workflowId, workflow(workflowId, "v2"));
        post("/workflows/" + workflowId + "/publish", "");

        assertThat(getRun(runId).at("/definition_snapshot/nodes/0/params/message").asString()).isEqualTo("v1");
        String newRunId = trigger(workflowId, "{\"input\": {}}");
        assertThat(getRun(newRunId).at("/definition_snapshot/nodes/0/params/message").asString()).isEqualTo("v2");
    }

    @Test
    void snapshotNeverContainsTheWebhookSecret() {
        String runId = trigger("wf_expense_approval", "{\"input\": {\"amount_usd\": 40}}");

        JsonNode trigger = getRun(runId).at("/definition_snapshot/trigger");
        assertThat(trigger.get("type").asString()).isEqualTo("webhook");
        assertThat(trigger.has("secret")).isFalse();
    }

    @Test
    void draftOnlyWorkflowCannotBeTriggered() {
        String id = "wf_run_" + UUID.randomUUID().toString().substring(0, 8);
        post("/workflows", workflow(id, "draft"));

        assertThat(post("/workflows/" + id + "/trigger", "{\"input\": {}}"))
                .hasStatus(HttpStatus.CONFLICT)
                .bodyJson().extractingPath("$.error.code").isEqualTo("workflow_not_published");
    }

    @Test
    void nonObjectInputIsRejected() {
        assertThat(post("/workflows/wf_expense_approval/trigger", "{\"input\": [1, 2]}"))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson().extractingPath("$.error.code").isEqualTo("invalid_input");
    }

    @Test
    void unknownWorkflowOrRunIs404() {
        assertThat(post("/workflows/wf_nope/trigger", "{\"input\": {}}")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(get("/runs/run_nope")).hasStatus(HttpStatus.NOT_FOUND);
    }
}
