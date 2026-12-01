package com.relay.engine;

import java.time.Duration;
import tools.jackson.databind.JsonNode;

/** What a node execution tells the engine to do next. A null next node means the run is done. */
public sealed interface NodeOutcome {

    JsonNode output();

    String nextNodeId();

    /** Continue right away. */
    record Next(JsonNode output, String nextNodeId) implements NodeOutcome {
    }

    /** Continue after {@code delay}; the run is parked in the database meanwhile. */
    record Wait(JsonNode output, String nextNodeId, Duration delay) implements NodeOutcome {
    }

    /** Pause until a human decides; {@code message} is shown to the approver. */
    record AwaitApproval(JsonNode output, String nextNodeId, String message) implements NodeOutcome {
    }
}
