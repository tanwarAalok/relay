package com.relay.ai;

/** Tokens billed while executing one step: every model call counts, failed ones and repairs included. */
public final class TokenUsage {

    private long input;
    private long output;

    void add(long inputTokens, long outputTokens) {
        input += inputTokens;
        output += outputTokens;
    }

    public long input() {
        return input;
    }

    public long output() {
        return output;
    }

    public long total() {
        return input + output;
    }
}
