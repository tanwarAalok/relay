package com.relay.engine;

/**
 * A node could not complete. {@code retryable} failures (timeouts, connection errors, 5xx, 429)
 * are tried again with backoff; the rest fail the step at once.
 */
public class NodeFailure extends RuntimeException {

    private final String code;
    private final boolean retryable;

    public NodeFailure(String code, String message, boolean retryable) {
        super(message);
        this.code = code;
        this.retryable = retryable;
    }

    public static NodeFailure permanent(String code, String message) {
        return new NodeFailure(code, message, false);
    }

    public String code() {
        return code;
    }

    public boolean retryable() {
        return retryable;
    }
}
