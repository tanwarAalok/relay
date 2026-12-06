package com.relay.catalog;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import java.util.List;
import java.util.Map;

/**
 * A node type from the catalog.
 *
 * @param sideEffect       calls to the outside world must carry an Idempotency-Key
 * @param requiresApproval the engine refuses to run it without an earlier approved approval
 * @param branches         outgoing edge names for branching nodes (condition: on_true/on_false);
 *                         empty means the node uses a single {@code next} edge
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record NodeType(
        String type,
        String description,
        @JsonProperty("side_effect") @JsonSetter(nulls = Nulls.AS_EMPTY) boolean sideEffect,
        @JsonProperty("requires_approval") @JsonSetter(nulls = Nulls.AS_EMPTY) boolean requiresApproval,
        Map<String, ParamSpec> params,
        List<String> branches) {

    public NodeType {
        params = params == null ? Map.of() : Map.copyOf(params);
        branches = branches == null ? List.of() : List.copyOf(branches);
    }

    public boolean isBranching() {
        return !branches.isEmpty();
    }
}
