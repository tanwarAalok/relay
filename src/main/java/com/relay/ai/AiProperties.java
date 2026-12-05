package com.relay.ai;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param model     model id on the gateway, e.g. anthropic/claude-opus-5.5
 * @param baseUrl   OpenAI-compatible API base; OpenRouter by default
 * @param apiKey    blank = ai steps fail with ai_not_configured; everything else still runs
 * @param timeout   per model call; a timeout is retried by the engine like any network failure
 * @param maxTokens output cap per call, reasoning included
 */
@ConfigurationProperties("relay.ai")
public record AiProperties(String model, String baseUrl, String apiKey, Duration timeout, long maxTokens) {
}
