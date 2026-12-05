package com.relay.ai;

import com.relay.engine.NodeFailure;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One chat-completions call with a JSON-schema response format, through OpenRouter (any
 * OpenAI-compatible endpoint works). No client-side retries: the engine owns retries, so every
 * attempt is counted on the step.
 */
@Component
class ChatModel {

    /** A message of the conversation; a repair adds the bad reply and the validation errors. */
    record Turn(boolean fromUser, String text) {
    }

    record Reply(String text, long inputTokens, long outputTokens) {
    }

    private final AiProperties props;
    private final JsonMapper json;
    private final RestClient http;

    ChatModel(AiProperties props, JsonMapper json) {
        this.props = props;
        this.json = json;
        var requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        requestFactory.setReadTimeout(props.timeout());
        this.http = RestClient.builder().requestFactory(requestFactory).build();
    }

    Reply complete(List<Turn> conversation, Map<String, Object> schema) {
        if (!StringUtils.hasText(props.apiKey())) {
            throw NodeFailure.permanent("ai_not_configured", "No model API key: set OPENROUTER_API_KEY");
        }
        var request = Map.of(
                "model", props.model(),
                "max_tokens", props.maxTokens(),
                "messages", conversation.stream()
                        .map(t -> Map.of("role", t.fromUser() ? "user" : "assistant", "content", t.text()))
                        .toList(),
                "response_format", Map.of("type", "json_schema",
                        "json_schema", Map.of("name", "output", "strict", true, "schema", schema)),
                // route only to providers that honour response_format, instead of silently ignoring it
                "provider", Map.of("require_parameters", true));

        JsonNode body = send(request);
        JsonNode error = body.path("error"); // OpenRouter can report a failure inside a 200
        if (!error.isMissingNode() && !error.isNull()) {
            int code = error.path("code").asInt(500);
            throw new NodeFailure("ai_http_" + code, error.path("message").asString(), retryable(code));
        }
        long in = body.path("usage").path("prompt_tokens").asLong();
        long out = body.path("usage").path("completion_tokens").asLong();
        JsonNode choice = body.path("choices").path(0);
        String finish = choice.path("finish_reason").asString("");
        JsonNode message = choice.path("message");
        if (finish.equals("content_filter") || message.path("refusal").isString()) {
            throw new AiFailure("ai_refused", "The model declined the request", in, out);
        }
        if (finish.equals("length")) {
            throw new AiFailure("ai_output_truncated", "The reply hit max_tokens (" + props.maxTokens() + ")", in, out);
        }
        return new Reply(message.path("content").asString(""), in, out);
    }

    private JsonNode send(Object request) {
        try {
            String body = http.post()
                    .uri(URI.create(props.baseUrl().replaceAll("/+$", "") + "/chat/completions"))
                    .header("Authorization", "Bearer " + props.apiKey())
                    .header("X-Title", "Relay")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(request))
                    .retrieve()
                    .body(String.class);
            return json.readTree(body);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            throw new NodeFailure("ai_http_" + status, "Model API returned " + status, retryable(status));
        } catch (ResourceAccessException e) {
            throw new NodeFailure("ai_unreachable", e.getMessage(), true); // includes timeouts
        }
    }

    /** 402 (out of credits) and other 4xx won't fix themselves; rate limits and outages might. */
    private static boolean retryable(int status) {
        return status == 408 || status == 429 || status >= 500;
    }
}
