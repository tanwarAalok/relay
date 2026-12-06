package com.relay.console;

import static org.assertj.core.api.Assertions.assertThat;

import com.relay.ApiTestSupport;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** The console: server-rendered pages behind a login session. */
class ConsoleTests extends ApiTestSupport {

    protected MockHttpSession signedIn() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(ConsoleSecurity.SIGNED_IN, true);
        return session;
    }

    protected MvcTestResult page(String uri) {
        return mvc.get().uri(uri).session(signedIn()).exchange();
    }

    protected static String html(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void pagesRedirectToLoginWithoutASession() {
        assertThat(mvc.get().uri("/console/workflows")).hasStatus(HttpStatus.FOUND)
                .redirectedUrl().isEqualTo("/console/login");
    }

    @Test
    void theBearerTokenAloneDoesNotOpenTheConsole() {
        // the API's header auth and the console's session auth are separate doors
        assertThat(get("/console/workflows")).hasStatus(HttpStatus.FOUND);
    }

    @Test
    void aWrongTokenIsRejected() {
        MvcTestResult result = mvc.post().uri("/console/login").param("token", "nope").exchange();
        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(html(result)).contains("That token is not valid.");
    }

    @Test
    void theRightTokenStartsASession() {
        MvcTestResult result = mvc.post().uri("/console/login").param("token", "relay-dev-token").exchange();
        assertThat(result).hasStatus(HttpStatus.FOUND).redirectedUrl().isEqualTo("/console");
        assertThat(result.getRequest().getSession(false).getAttribute(ConsoleSecurity.SIGNED_IN)).isEqualTo(true);
    }

    @Test
    void signingOutEndsTheSession() {
        MockHttpSession session = signedIn();
        assertThat(mvc.post().uri("/console/logout").session(session)).hasStatus(HttpStatus.FOUND);
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void workflowsPageListsTheSeededWorkflows() {
        MvcTestResult result = page("/console/workflows");
        assertThat(result).hasStatusOk();
        assertThat(html(result)).contains("wf_support_triage", "Support ticket triage", "webhook", "wf_slow_fulfillment");
    }

    @Test
    void theStylesheetNeedsNoSession() {
        assertThat(mvc.get().uri("/console/console.css")).hasStatusOk();
    }
}
