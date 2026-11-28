package com.relay.run;

import com.fasterxml.jackson.annotation.JsonProperty;

/** How a run was started. */
public enum RunTrigger {
    @JsonProperty("manual") MANUAL,
    @JsonProperty("webhook") WEBHOOK
}
