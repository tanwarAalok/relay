package com.relay.engine;

import com.relay.ai.AiStep;
import com.relay.ai.TokenUsage;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/**
 * Executes one node with params already resolved. Side-effect calls carry the step's
 * idempotency key, so a retry or a resume after a crash is deduplicated by the receiver.
 */
@Component
public class NodeExecutor {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

    private final String worldUrl;
    private final JsonMapper json;
    private final RestClient http;
    private final AiStep ai;

    public NodeExecutor(@Value("${relay.world-url}") String worldUrl, JsonMapper json, AiStep ai) {
        this.worldUrl = worldUrl.replaceAll("/+$", "");
        this.json = json;
        this.ai = ai;
        var requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
        requestFactory.setReadTimeout(READ_TIMEOUT);
        this.http = RestClient.builder().requestFactory(requestFactory).build();
    }

    /**
     * @param node   the node as written in the definition (type, edges)
     * @param input  its params after template resolution
     * @param usage  collects the tokens of any model calls, failed ones included
     */
    public NodeOutcome execute(JsonNode node, JsonNode input, String idempotencyKey, TokenUsage usage) {
        String type = node.path("type").asString();
        String next = node.path("next").asString(null);
        return switch (type) {
            case "condition" -> condition(node, input);
            case "delay" -> new NodeOutcome.Wait(empty(), next,
                    Duration.ofMillis(Math.round(input.path("seconds").asDouble() * 1000)));
            case "notify" -> new NodeOutcome.Next(notify(input, idempotencyKey), next);
            case "http_request" -> new NodeOutcome.Next(httpRequest(input, idempotencyKey), next);
            case "approval" -> new NodeOutcome.AwaitApproval(empty(), next, input.path("message").asString());
            case "order_action" -> new NodeOutcome.Next(orderAction(input, idempotencyKey), next);
            case "ai" -> new NodeOutcome.Next(ai.run(input, usage), next);
            default -> throw NodeFailure.permanent("node_type_not_supported", "Unknown node type '" + type + "'");
        };
    }

    private NodeOutcome condition(JsonNode node, JsonNode input) {
        JsonNode left = input.path("left");
        JsonNode right = input.path("right");
        String op = input.path("op").asString();
        boolean result = switch (op) {
            case "equals" -> text(left).equals(text(right));
            case "not_equals" -> !text(left).equals(text(right));
            case "contains" -> text(left).contains(text(right));
            case "greater_than" -> number(left, op).compareTo(number(right, op)) > 0;
            case "less_than" -> number(left, op).compareTo(number(right, op)) < 0;
            default -> throw NodeFailure.permanent("invalid_condition", "Unknown operator '" + op + "'");
        };
        ObjectNode output = JsonNodeFactory.instance.objectNode().put("result", result);
        return new NodeOutcome.Next(output, node.path(result ? "on_true" : "on_false").asString(null));
    }

    private JsonNode notify(JsonNode input, String idempotencyKey) {
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        String path;
        if ("email".equals(input.path("channel").asString())) {
            path = "/email/send";
            body.put("to", input.path("to").asString());
            if (input.has("subject")) {
                body.put("subject", input.path("subject").asString());
            }
        } else {
            path = "/chat/message";
            body.put("channel", input.path("to").asString());
        }
        body.put("message", input.path("message").asString());
        return call(HttpMethod.POST, worldUrl + path, Map.of(), body, idempotencyKey).body();
    }

    /**
     * Refund or replacement on the external order system. Only reached after the engine's
     * approval gate. The order id may come from user input, so it is encoded as one path segment.
     */
    private JsonNode orderAction(JsonNode input, String idempotencyKey) {
        String action = input.path("action").asString();
        if (!action.equals("refund") && !action.equals("replacement")) {
            throw NodeFailure.permanent("invalid_action", "Unknown order action '" + action + "'");
        }
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        if (action.equals("refund") && input.has("amount_usd")) {
            body.set("amount_usd", input.get("amount_usd")); // omitted = full refund
        }
        String orderId = UriUtils.encodePathSegment(input.path("order_id").asString(), StandardCharsets.UTF_8);
        return call(HttpMethod.POST, worldUrl + "/orders/" + orderId + "/" + action, Map.of(), body,
                idempotencyKey).body();
    }

    private JsonNode httpRequest(JsonNode input, String idempotencyKey) {
        HttpMethod method = HttpMethod.valueOf(input.path("method").asString());
        Map<String, String> headers = new LinkedHashMap<>();
        input.path("headers").properties().forEach(h -> headers.put(h.getKey(), h.getValue().asString()));
        JsonNode body = input.has("body") ? input.get("body") : null;
        String key = method == HttpMethod.GET ? null : idempotencyKey; // GET has no side effect
        Response response = call(method, input.path("url").asString(), headers, body, key);
        return JsonNodeFactory.instance.objectNode()
                .put("status", response.status())
                .set("body", response.body());
    }

    private record Response(int status, JsonNode body) {
    }

    /** 2xx → response; 5xx/429/network → retryable failure; other 4xx → permanent failure. */
    private Response call(HttpMethod method, String url, Map<String, String> headers, JsonNode body,
                          String idempotencyKey) {
        try {
            // a URI, not a String: RestClient would treat a String as a template and encode it again
            var request = http.method(method).uri(URI.create(url)).headers(h -> {
                headers.forEach(h::set);
                if (idempotencyKey != null) {
                    h.set("Idempotency-Key", idempotencyKey);
                }
            });
            if (body != null) {
                request = request.contentType(MediaType.APPLICATION_JSON).body(json.writeValueAsString(body));
            }
            Response response = request.exchange((req, res) ->
                    new Response(res.getStatusCode().value(), parse(res.getBody().readAllBytes())), true);
            int status = response.status();
            if (status >= 200 && status < 300) {
                return response;
            }
            boolean retryable = status >= 500 || status == 429;
            throw new NodeFailure("http_" + status, method + " " + url + " answered " + status
                    + ": " + abbreviate(response.body().toString()), retryable);
        } catch (ResourceAccessException e) {
            throw new NodeFailure("http_unreachable", method + " " + url + " failed: " + e.getMostSpecificCause().getMessage(), true);
        } catch (IllegalArgumentException e) {
            throw NodeFailure.permanent("invalid_url", "Invalid URL '" + url + "'");
        }
    }

    private JsonNode parse(byte[] bytes) {
        if (bytes.length == 0) {
            return empty();
        }
        try {
            return json.readTree(bytes);
        } catch (JacksonException e) {
            return StringNode.valueOf(new String(bytes, StandardCharsets.UTF_8));
        }
    }

    private static String text(JsonNode value) {
        return value.isValueNode() ? value.asString() : value.toString();
    }

    private static BigDecimal number(JsonNode value, String op) {
        try {
            return new BigDecimal(text(value).trim());
        } catch (NumberFormatException e) {
            throw NodeFailure.permanent("invalid_condition",
                    "'" + op + "' needs numbers on both sides, got '" + text(value) + "'");
        }
    }

    private static String abbreviate(String s) {
        return s.length() <= 200 ? s : s.substring(0, 200) + "…";
    }

    private static ObjectNode empty() {
        return JsonNodeFactory.instance.objectNode();
    }
}
