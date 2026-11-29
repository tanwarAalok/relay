package com.relay.engine;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/**
 * Replaces {@code {{path}}} placeholders in node params with values from the run.
 * <ul>
 *   <li>Paths are dot-separated, rooted at {@code trigger.body} or {@code nodes.<id>.output}.</li>
 *   <li>A string that is exactly one placeholder keeps the value's JSON type (a number stays a number).</li>
 *   <li>A placeholder inside text is rendered as text.</li>
 *   <li>A missing or null value is an error: a message never goes out with a blank in it.</li>
 * </ul>
 * No expressions, filters or arithmetic: templates only look values up.
 */
public final class TemplateResolver {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([^{}]+?)\\s*}}");

    private TemplateResolver() {
    }

    /** A resolved deep copy of {@code params}; the input is not modified. */
    public static JsonNode resolve(JsonNode params, JsonNode context) {
        if (params == null || params.isMissingNode()) {
            return JsonNodeFactory.instance.objectNode();
        }
        if (params.isString()) {
            return resolveString(params.asString(), context);
        }
        if (params.isObject()) {
            ObjectNode out = JsonNodeFactory.instance.objectNode();
            for (Map.Entry<String, JsonNode> field : params.properties()) {
                out.set(field.getKey(), resolve(field.getValue(), context));
            }
            return out;
        }
        if (params.isArray()) {
            ArrayNode out = JsonNodeFactory.instance.arrayNode();
            params.forEach(item -> out.add(resolve(item, context)));
            return out;
        }
        return params.deepCopy();
    }

    private static JsonNode resolveString(String text, JsonNode context) {
        Matcher whole = PLACEHOLDER.matcher(text);
        if (whole.matches()) {
            return lookup(whole.group(1), context).deepCopy();
        }
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            JsonNode value = lookup(m.group(1), context);
            String rendered = value.isValueNode() ? value.asString() : value.toString();
            m.appendReplacement(out, Matcher.quoteReplacement(rendered));
        }
        m.appendTail(out);
        return StringNode.valueOf(out.toString());
    }

    private static JsonNode lookup(String path, JsonNode context) {
        JsonNode node = context;
        for (String segment : path.split("\\.")) {
            node = node.path(segment);
        }
        if (node.isMissingNode() || node.isNull()) {
            throw new TemplateException(path);
        }
        return node;
    }

    /** A placeholder pointed at a value the run doesn't have (yet). */
    public static class TemplateException extends RuntimeException {

        private final String path;

        TemplateException(String path) {
            super("Template '{{" + path + "}}' has no value in this run");
            this.path = path;
        }

        public String path() {
            return path;
        }
    }
}
