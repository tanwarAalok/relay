package com.relay.ai;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param model     Claude model id used by every ai node
 * @param baseUrl   API base URL; blank = the SDK default (or ANTHROPIC_BASE_URL)
 * @param apiKey    blank = the SDK's own lookup (ANTHROPIC_API_KEY, or an `ant auth login` profile)
 * @param timeout   per model call; a timeout is retried by the engine like any network failure
 * @param maxTokens output cap per call, thinking included
 */
@ConfigurationProperties("relay.ai")
public record AiProperties(String model, String baseUrl, String apiKey, Duration timeout, long maxTokens) {
}
