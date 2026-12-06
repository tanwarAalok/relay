package com.relay.api;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** The shared demo token. Checked by the API filter (bearer header) and the console login. */
@Component
public class ApiToken {

    private final byte[] expected;

    ApiToken(@Value("${relay.api-token}") String apiToken) {
        if (apiToken == null || apiToken.isBlank()) {
            throw new IllegalStateException("relay.api-token must be set");
        }
        this.expected = apiToken.getBytes(StandardCharsets.UTF_8);
    }

    /** Constant-time comparison, so response timing doesn't reveal how much of the token matched. */
    public boolean matches(String presented) {
        return presented != null && MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8), expected);
    }
}
