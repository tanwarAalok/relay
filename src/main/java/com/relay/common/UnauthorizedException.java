package com.relay.common;

/** Missing or wrong credentials (e.g. a webhook secret). Mapped to HTTP 401. */
public class UnauthorizedException extends RuntimeException {

    private final String code;

    public UnauthorizedException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
