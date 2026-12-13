package com.relay.ai;

import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Structured outputs accept a subset of JSON Schema. The model is constrained by that subset;
 * the full schema is still checked locally, and what only the full schema catches (a summary
 * over maxLength, say) goes to the repair attempt.
 */
final class OutputSchemas {

    /** Keywords structured outputs rejects; dropped from what is sent, still validated locally. */
    private static final Set<String> UNSUPPORTED = Set.of(
            "minLength", "maxLength", "pattern",
            "minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum", "multipleOf",
            "minItems", "maxItems", "uniqueItems", "minProperties", "maxProperties");
    private static final Set<String> SCHEMA_MAPS = Set.of("properties", "$defs", "definitions");
    private static final Set<String> SCHEMA_LISTS = Set.of("anyOf", "allOf", "prefixItems");
    private static final Set<String> SCHEMA_VALUES = Set.of("items", "not");

    private OutputSchemas() {
    }

    /** The schema as the API accepts it: unsupported keywords removed, objects closed. */
    static JsonNode forApi(JsonNode schema) {
        if (!schema.isObject()) {
            return schema;
        }
        ObjectNode out = ((ObjectNode) schema).objectNode();
        for (var field : schema.properties()) {
            String key = field.getKey();
            JsonNode value = field.getValue();
            if (UNSUPPORTED.contains(key)) {
                continue;
            }
            if (SCHEMA_MAPS.contains(key) && value.isObject()) {
                ObjectNode map = out.putObject(key);
                value.properties().forEach(e -> map.set(e.getKey(), forApi(e.getValue())));
            } else if (SCHEMA_LISTS.contains(key) && value.isArray()) {
                ArrayNode list = out.putArray(key);
                value.forEach(item -> list.add(forApi(item)));
            } else if (SCHEMA_VALUES.contains(key)) {
                out.set(key, forApi(value));
            } else {
                out.set(key, value);
            }
        }
        if ("object".equals(schema.path("type").asString(null))) {
            out.put("additionalProperties", false); // required by structured outputs
        }
        return out;
    }
}
