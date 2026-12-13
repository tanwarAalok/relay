package com.relay.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.relay.ApiTestSupport;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** The built web app is served without the API token, and deep links reach its index.html. */
class WebAppServingTests extends ApiTestSupport {

    private String body(String uri) {
        return new String(mvc.get().uri(uri).exchange().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    @Test
    void theRootLeadsToTheApp() {
        assertThat(mvc.get().uri("/")).hasStatus(HttpStatus.FOUND).redirectedUrl().isEqualTo("/app/");
    }

    @Test
    void deepLinksGetTheAppShell() {
        assertThat(mvc.get().uri("/app/")).hasForwardedUrl("/app/index.html"); // MockMvc doesn't follow forwards
        assertThat(body("/app/runs/run_123")).contains("<div id=\"root\">");
    }

    @Test
    void theShellIsNeverCachedButHashedAssetsAre() {
        var shell = mvc.get().uri("/app/runs/run_123").exchange().getResponse();
        assertThat(shell.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(shell.getHeader("Last-Modified")).isNull();

        String asset = body("/app/runs/run_123").replaceAll("(?s).*?/app/(assets/[^\"]+\\.js).*", "$1");
        var file = mvc.get().uri("/app/" + asset).exchange().getResponse();
        assertThat(file.getStatus()).isEqualTo(200);
        assertThat(file.getHeader("Cache-Control")).contains("max-age=31536000", "immutable");
    }

    @Test
    void aMissingAssetIsA404NotTheShell() {
        assertThat(mvc.get().uri("/app/assets/missing.js")).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void theApiStillNeedsCredentials() {
        assertThat(mvc.get().uri("/workflows")).hasStatus(HttpStatus.UNAUTHORIZED);
    }
}
