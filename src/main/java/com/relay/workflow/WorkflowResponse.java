package com.relay.workflow;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

/** Full workflow view: both definitions, so an editor sees what runs and what is pending. Secrets are masked. */
public record WorkflowResponse(
        String id,
        String name,
        String description,
        WorkflowStatus status,
        boolean hasDraft,
        JsonNode publishedDefinition,
        JsonNode draftDefinition,
        long version,
        Instant createdAt,
        Instant updatedAt) {

    public static WorkflowResponse from(Workflow workflow) {
        return new WorkflowResponse(
                workflow.getId(),
                workflow.getName(),
                workflow.getDescription(),
                workflow.status(),
                workflow.hasDraft(),
                SecretMasking.masked(workflow.publishedDefinition().orElse(null)),
                SecretMasking.masked(workflow.draftDefinition().orElse(null)),
                workflow.getVersion(),
                workflow.getCreatedAt(),
                workflow.getUpdatedAt());
    }
}
