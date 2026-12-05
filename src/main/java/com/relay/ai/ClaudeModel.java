package com.relay.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.NoCredentialsException;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaJsonOutputFormat;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.relay.engine.NodeFailure;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * One call to Claude with structured output. The SDK's own retries are off: the engine owns
 * retries, so every attempt is counted on the step and backs off with the rest of the system.
 */
@Component
class ClaudeModel {

    /** A message of the conversation; a repair adds the bad reply and the validation errors. */
    record Turn(boolean fromUser, String text) {
    }

    record Reply(String text, long inputTokens, long outputTokens) {
    }

    private final AiProperties props;
    private volatile AnthropicClient client;

    ClaudeModel(AiProperties props) {
        this.props = props;
    }

    Reply complete(List<Turn> conversation, Map<String, Object> schema) {
        var params = MessageCreateParams.builder()
                .model(props.model())
                .maxTokens(props.maxTokens())
                .outputConfig(BetaOutputConfig.builder()
                        .effort(BetaOutputConfig.Effort.LOW) // classification-sized work
                        .format(BetaJsonOutputFormat.builder()
                                .schema(BetaJsonOutputFormat.Schema.builder()
                                        .putAllAdditionalProperties(asJsonValues(schema))
                                        .build())
                                .build())
                        .build())
                // a safety refusal is retried server-side on a model chosen for that refusal
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .fallbacksDefault();
        for (Turn turn : conversation) {
            if (turn.fromUser()) {
                params.addUserMessage(turn.text());
            } else {
                params.addAssistantMessage(turn.text());
            }
        }
        BetaMessage message = send(params.build());
        long in = message.usage().inputTokens();
        long out = message.usage().outputTokens();
        BetaStopReason stop = message.stopReason().orElse(null);
        if (BetaStopReason.REFUSAL.equals(stop)) {
            throw new AiFailure("ai_refused", "The model declined the request", in, out);
        }
        if (BetaStopReason.MAX_TOKENS.equals(stop)) {
            throw new AiFailure("ai_output_truncated", "The reply hit max_tokens (" + props.maxTokens() + ")", in, out);
        }
        String text = message.content().stream()
                .flatMap(block -> block.text().stream())
                .map(block -> block.text())
                .collect(Collectors.joining());
        return new Reply(text, in, out);
    }

    private BetaMessage send(MessageCreateParams params) {
        try {
            return client().beta().messages().create(params);
        } catch (NoCredentialsException e) {
            throw NodeFailure.permanent("ai_not_configured", "No Claude credentials: set ANTHROPIC_API_KEY");
        } catch (AnthropicServiceException e) {
            int status = e.statusCode();
            boolean transient_ = status == 408 || status == 409 || status == 429 || status >= 500;
            throw new NodeFailure("ai_http_" + status, e.getMessage(), transient_);
        } catch (AnthropicIoException e) {
            throw new NodeFailure("ai_unreachable", e.getMessage(), true); // includes timeouts
        }
    }

    /** Built on first use, so the app starts (and runs other workflows) without credentials. */
    private AnthropicClient client() {
        if (client == null) {
            synchronized (this) {
                if (client == null) {
                    var builder = AnthropicOkHttpClient.builder().fromEnv()
                            .timeout(props.timeout())
                            .maxRetries(0);
                    if (StringUtils.hasText(props.baseUrl())) {
                        builder.baseUrl(props.baseUrl());
                    }
                    if (StringUtils.hasText(props.apiKey())) {
                        builder.apiKey(props.apiKey());
                    }
                    client = builder.build();
                }
            }
        }
        return client;
    }

    private static Map<String, JsonValue> asJsonValues(Map<String, Object> schema) {
        Map<String, JsonValue> values = new LinkedHashMap<>();
        schema.forEach((key, value) -> values.put(key, JsonValue.from(value)));
        return values;
    }
}
