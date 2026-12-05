package com.relay.ai;

import com.relay.engine.NodeFailure;

/** A model call that failed after it was billed: the tokens still count. */
class AiFailure extends NodeFailure {

    final long inputTokens;
    final long outputTokens;

    AiFailure(String code, String message, long inputTokens, long outputTokens) {
        super(code, message, false);
        this.inputTokens = inputTokens;
        this.outputTokens = outputTokens;
    }
}
