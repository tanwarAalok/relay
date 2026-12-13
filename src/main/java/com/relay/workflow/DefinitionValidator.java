package com.relay.workflow;

import com.relay.catalog.NodeCatalog;
import com.relay.catalog.NodeType;
import com.relay.catalog.ParamSpec;
import com.relay.catalog.TriggerType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Checks a workflow definition (in the seed JSON shape) against the node catalog.
 *
 * <p>Works on the raw JSON tree rather than typed objects, so malformed input of any shape
 * produces clear errors instead of a deserialization failure, and every problem is reported
 * at once. Loops (backward jumps) are deliberately allowed: the run's step cap bounds them.
 */
@Component
public class DefinitionValidator {

    private static final List<String> SINGLE_EDGE = List.of("next");

    private final NodeCatalog catalog;

    public DefinitionValidator(NodeCatalog catalog) {
        this.catalog = catalog;
    }

    public List<ValidationError> validate(JsonNode definition) {
        List<ValidationError> errors = new ArrayList<>();
        if (definition == null || !definition.isObject()) {
            errors.add(new ValidationError("invalid_definition", "Definition must be a JSON object"));
            return errors;
        }

        requireText(definition, "id", errors);
        requireText(definition, "name", errors);
        validateTrigger(definition.path("trigger"), errors);
        validateLimits(definition.path("limits"), errors);

        Map<String, JsonNode> nodesById = collectNodes(definition.path("nodes"), errors);
        for (JsonNode node : nodesById.values()) {
            validateNode(node, nodesById, errors);
        }

        String entry = text(definition.path("entry"));
        if (entry == null) {
            errors.add(new ValidationError("invalid_entry", "Definition must have an 'entry' node id"));
        } else if (!nodesById.isEmpty() && !nodesById.containsKey(entry)) {
            errors.add(new ValidationError("invalid_entry", "Entry points to nonexistent node '" + entry + "'"));
        }
        return errors;
    }

    private void validateTrigger(JsonNode trigger, List<ValidationError> errors) {
        if (!trigger.isObject()) {
            errors.add(new ValidationError("invalid_trigger", "Definition must have a 'trigger' object"));
            return;
        }
        String type = text(trigger.path("type"));
        TriggerType triggerType = type == null ? null : catalog.triggerType(type).orElse(null);
        if (triggerType == null) {
            errors.add(new ValidationError("invalid_trigger",
                    "Unknown trigger type '" + type + "' (allowed: " + catalog.triggers().keySet() + ")"));
            return;
        }
        triggerType.config().forEach((field, spec) -> {
            if (spec.required() && isAbsent(trigger.path(field))) {
                errors.add(new ValidationError("invalid_trigger",
                        "Trigger '" + type + "' is missing required field '" + field + "'"));
            }
        });
    }

    private void validateLimits(JsonNode limits, List<ValidationError> errors) {
        if (limits.isMissingNode() || limits.isNull()) {
            return; // optional: the engine applies a default step cap
        }
        if (!limits.isObject()) {
            errors.add(new ValidationError("invalid_limits", "'limits' must be an object"));
            return;
        }
        JsonNode maxSteps = limits.path("max_steps");
        if (!maxSteps.isMissingNode() && !(maxSteps.isIntegralNumber() && maxSteps.asLong() >= 1)) {
            errors.add(new ValidationError("invalid_limits", "'limits.max_steps' must be a positive integer"));
        }
    }

    private Map<String, JsonNode> collectNodes(JsonNode nodes, List<ValidationError> errors) {
        Map<String, JsonNode> nodesById = new LinkedHashMap<>();
        if (!nodes.isArray() || nodes.isEmpty()) {
            errors.add(new ValidationError("invalid_definition", "Definition must have a non-empty 'nodes' array"));
            return nodesById;
        }
        for (int i = 0; i < nodes.size(); i++) {
            JsonNode node = nodes.get(i);
            String id = node.isObject() ? text(node.path("id")) : null;
            if (id == null) {
                errors.add(new ValidationError("invalid_definition", "Node at index " + i + " must have an 'id'"));
            } else if (nodesById.putIfAbsent(id, node) != null) {
                errors.add(new ValidationError("duplicate_node_id", "Node id '" + id + "' is used more than once"));
            }
        }
        return nodesById;
    }

    private void validateNode(JsonNode node, Map<String, JsonNode> nodesById, List<ValidationError> errors) {
        String id = text(node.path("id"));
        String type = text(node.path("type"));
        NodeType nodeType = type == null ? null : catalog.nodeType(type).orElse(null);
        if (nodeType == null) {
            errors.add(new ValidationError("invalid_node_type", "Node '" + id + "' has unknown type '" + type + "'"));
            return;
        }
        validateParams(id, nodeType, node.path("params"), errors);
        validateEdges(id, nodeType, node, nodesById, errors);
    }

    private void validateParams(String id, NodeType nodeType, JsonNode params, List<ValidationError> errors) {
        if (!params.isMissingNode() && !params.isNull() && !params.isObject()) {
            errors.add(new ValidationError("invalid_param", "Node '" + id + "': 'params' must be an object"));
            return;
        }
        String label = "Node '" + id + "' (" + nodeType.type() + ")";

        nodeType.params().forEach((name, spec) -> {
            JsonNode value = params.path(name);
            if (isAbsent(value)) {
                if (spec.required()) {
                    errors.add(new ValidationError("missing_param", label + " is missing required param '" + name + "'"));
                }
                return;
            }
            String problem = checkValue(spec, value);
            if (problem != null) {
                errors.add(new ValidationError("invalid_param", label + " param '" + name + "' " + problem));
            }
        });

        for (String name : params.propertyNames()) {
            if (!nodeType.params().containsKey(name)) {
                errors.add(new ValidationError("invalid_param", label + " has unknown param '" + name + "'"));
            }
        }
    }

    /** Returns a description of what is wrong with the value, or null if it matches the spec. */
    private static String checkValue(ParamSpec spec, JsonNode value) {
        boolean typeOk = switch (spec.type() == null ? "" : spec.type()) {
            case "string" -> value.isString();
            case "number" -> value.isNumber();
            case "object" -> value.isObject();
            case "boolean" -> value.isBoolean();
            default -> true; // types the catalog doesn't constrain
        };
        if (!typeOk) {
            return "must be a " + spec.type();
        }
        if (!spec.allowedValues().isEmpty() && value.isString() && !isTemplate(value.asString())
                && !spec.allowedValues().contains(value.asString())) {
            return "must be one of " + spec.allowedValues() + " but was '" + value.asString() + "'";
        }
        return null;
    }

    private static void validateEdges(String id, NodeType nodeType, JsonNode node,
                                      Map<String, JsonNode> nodesById, List<ValidationError> errors) {
        List<String> allowed = nodeType.isBranching() ? nodeType.branches() : SINGLE_EDGE;

        for (String edge : List.of("next", "on_true", "on_false")) {
            JsonNode target = node.path(edge);
            if (allowed.contains(edge)) {
                checkTarget(id, edge, target, nodeType.isBranching(), nodesById, errors);
            } else if (!isAbsent(target)) {
                errors.add(new ValidationError("invalid_edges",
                        "Node '" + id + "' (" + nodeType.type() + ") cannot have '" + edge + "'"
                                + " (allowed: " + allowed + ")"));
            }
        }
    }

    private static void checkTarget(String id, String edge, JsonNode target, boolean required,
                                    Map<String, JsonNode> nodesById, List<ValidationError> errors) {
        if (isAbsent(target)) {
            if (required) {
                errors.add(new ValidationError("invalid_edges", "Node '" + id + "' must have '" + edge + "'"));
            }
            return; // a missing/null 'next' ends the run
        }
        String targetId = text(target);
        if (targetId == null) {
            errors.add(new ValidationError("invalid_edges", "Node '" + id + "': '" + edge + "' must be a node id"));
        } else if (!nodesById.containsKey(targetId)) {
            errors.add(new ValidationError("dangling_reference",
                    "Node '" + id + "' " + edge + " points to nonexistent node '" + targetId + "'"));
        }
    }

    private static void requireText(JsonNode parent, String field, List<ValidationError> errors) {
        if (text(parent.path(field)) == null) {
            errors.add(new ValidationError("invalid_definition", "Definition must have a non-empty '" + field + "'"));
        }
    }

    private static String text(JsonNode node) {
        return node.isString() && !node.asString().isBlank() ? node.asString() : null;
    }

    private static boolean isAbsent(JsonNode node) {
        return node.isMissingNode() || node.isNull();
    }

    private static boolean isTemplate(String value) {
        return value.contains("{{");
    }
}
