package com.relay.engine;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param enabled       run the background poller (tests turn it off and drive the worker directly)
 * @param pollInterval  pause between polls when there is nothing to do
 * @param batchSize     most runs claimed per poll
 * @param lease         how long a claim lasts without renewal; a dead worker's runs come back after it
 * @param retryBackoff  wait before the first retry of a failed node; doubles each attempt
 */
@ConfigurationProperties("relay.worker")
public record WorkerProperties(boolean enabled, Duration pollInterval, int batchSize, Duration lease,
                               Duration retryBackoff) {
}
