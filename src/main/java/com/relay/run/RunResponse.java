package com.relay.run;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

/** A run as the API shows it. Steps (the trace) are added once the worker executes runs. */
public record RunResponse(
        String runId,
        String workflowId,
        RunStatus status,
        RunTrigger trigger,
        JsonNode input,
        JsonNode definitionSnapshot,
        Instant createdAt,
        Instant updatedAt) {

    static RunResponse from(Run run) {
        return new RunResponse(
                run.getId(),
                run.getWorkflowId(),
                run.getStatus(),
                run.getTrigger(),
                run.getInput(),
                run.getDefinitionSnapshot(),
                run.getCreatedAt(),
                run.getUpdatedAt());
    }
}
