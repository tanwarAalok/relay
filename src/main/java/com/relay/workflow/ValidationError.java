package com.relay.workflow;

/**
 * One problem found in a workflow definition.
 *
 * @param code    stable machine-readable code (e.g. {@code invalid_node_type})
 * @param message human-readable explanation naming the offending node or field
 */
public record ValidationError(String code, String message) {
}
