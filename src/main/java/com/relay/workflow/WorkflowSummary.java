package com.relay.workflow;

import java.time.Instant;

/** List view: no definitions, so listing stays cheap however large workflows get. */
public record WorkflowSummary(
        String id,
        String name,
        String description,
        WorkflowStatus status,
        boolean hasDraft,
        Instant updatedAt) {

    static WorkflowSummary from(Workflow workflow) {
        return new WorkflowSummary(
                workflow.getId(),
                workflow.getName(),
                workflow.getDescription(),
                workflow.status(),
                workflow.hasDraft(),
                workflow.getUpdatedAt());
    }
}
