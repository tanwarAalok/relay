package com.relay.workflow;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Draft: never published, so it can't be triggered yet. Published: has a frozen, runnable
 * definition (it may also carry unpublished draft edits).
 */
public enum WorkflowStatus {
    @JsonProperty("draft") DRAFT,
    @JsonProperty("published") PUBLISHED
}
