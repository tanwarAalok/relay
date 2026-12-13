package com.relay.run;

import com.fasterxml.jackson.annotation.JsonProperty;

/** The run state machine's states, using the contract's exact vocabulary. */
public enum RunStatus {
    @JsonProperty("queued") QUEUED,
    @JsonProperty("running") RUNNING,
    @JsonProperty("waiting_approval") WAITING_APPROVAL,
    @JsonProperty("succeeded") SUCCEEDED,
    @JsonProperty("failed") FAILED,
    @JsonProperty("cancelled") CANCELLED;

    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED || this == CANCELLED;
    }
}
