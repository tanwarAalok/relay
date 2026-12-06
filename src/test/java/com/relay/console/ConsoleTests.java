package com.relay.console;

import static org.assertj.core.api.Assertions.assertThat;

import com.relay.ApiTestSupport;
import com.relay.engine.RunWorker;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** The console: server-rendered pages behind a login session. */
class ConsoleTests extends ApiTestSupport {

    @Autowired
    RunWorker worker;

    @BeforeEach
    void quietStart() {
        worker.drain();
        WORLD.reset();
    }

    /** A published manual workflow with one chat notification. */
    private String publishedWorkflow() {
        String id = "wf_console_" + UUID.randomUUID().toString().substring(0, 8);
        post("/workflows", """
                {"id": "%s", "name": "Console test", "trigger": {"type": "manual"}, "entry": "hello",
                 "nodes": [{"id": "hello", "type": "notify",
                            "params": {"channel": "chat", "to": "#ops", "message": "hi {{trigger.body.who}}"}, "next": null}]}
                """.formatted(id));
        post("/workflows/" + id + "/publish", "");
        return id;
    }

    /** Starts a run from the console form; returns its id. */
    private String runFromConsole(String workflowId, String input) {
        MvcTestResult result = mvc.post().uri("/console/workflows/" + workflowId + "/run")
                .param("input", input).session(signedIn()).exchange();
        assertThat(result).hasStatus(HttpStatus.FOUND);
        return result.getResponse().getRedirectedUrl().substring("/console/runs/".length());
    }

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

    @Test
    void aManualWorkflowCanBeRunAndItsTraceShowsEachStep() {
        String runId = runFromConsole(publishedWorkflow(), "{\"who\": \"maya\"}");

        String queued = html(page("/console/runs/" + runId));
        assertThat(queued).contains("queued", "hx-get=\"/console/runs/" + runId + "/trace\"", "every 2s");

        worker.drain();

        String done = html(page("/console/runs/" + runId));
        assertThat(done).contains("succeeded", runId + ":hello:1", "hi maya", "delivered");
        assertThat(done).doesNotContain("hx-get="); // finished: polling stops
        assertThat(html(page("/console/runs"))).contains(runId);
    }

    @Test
    void theTraceFragmentIsJustTheSection() {
        String runId = runFromConsole(publishedWorkflow(), "{}");
        String fragment = html(page("/console/runs/" + runId + "/trace"));
        assertThat(fragment).startsWith("<section id=\"trace\"").doesNotContain("<nav");
    }

    @Test
    void invalidJsonInputIsReportedOnTheWorkflowsPage() {
        MvcTestResult result = mvc.post().uri("/console/workflows/" + publishedWorkflow() + "/run")
                .param("input", "{not json").session(signedIn()).exchange();
        assertThat(result).hasStatus(HttpStatus.FOUND).redirectedUrl().isEqualTo("/console/workflows");
        assertThat(result).flash().hasEntrySatisfying("error", e -> assertThat(e.toString()).contains("not valid JSON"));
    }

    @Test
    void aQueuedRunCanBeCancelled() {
        String runId = runFromConsole(publishedWorkflow(), "{}");

        assertThat(mvc.post().uri("/console/runs/" + runId + "/cancel").session(signedIn()))
                .hasStatus(HttpStatus.FOUND).flash().containsEntry("notice", "Run cancelled.");
        worker.drain();

        assertThat(html(page("/console/runs/" + runId))).contains("cancelled");
        assertThat(WORLD.requests()).isEmpty();
    }

    @Test
    void anUnknownRunIsANotFoundPage() {
        MvcTestResult result = page("/console/runs/run_nope");
        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(html(result)).contains("Run &#39;run_nope&#39; not found"); // escaped by Thymeleaf
    }

    /** A published manual workflow that asks for approval, then notifies. */
    private String workflowWithApproval() {
        String id = "wf_console_" + UUID.randomUUID().toString().substring(0, 8);
        post("/workflows", """
                {"id": "%s", "name": "Console approval", "trigger": {"type": "manual"}, "entry": "gate",
                 "nodes": [{"id": "gate", "type": "approval", "params": {"message": "Ship it, %s?"}, "next": "tell"},
                           {"id": "tell", "type": "notify",
                            "params": {"channel": "chat", "to": "#ops", "message": "approved"}, "next": null}]}
                """.formatted(id, id));
        post("/workflows/" + id + "/publish", "");
        return id;
    }

    private String pendingApprovalId(String runId) {
        return json(get("/runs/" + runId)).path("steps").path(0).path("approval_id").asString();
    }

    @Test
    void approvingFromTheInboxResumesTheRun() {
        String workflowId = workflowWithApproval();
        String runId = runFromConsole(workflowId, "{}");
        worker.drain();
        String approvalId = pendingApprovalId(runId);
        assertThat(html(page("/console/approvals"))).contains("Ship it, " + workflowId, approvalId, "Approve");

        assertThat(mvc.post().uri("/console/approvals/" + approvalId + "/approve").session(signedIn()))
                .hasStatus(HttpStatus.FOUND).flash().containsEntry("notice", "Approved: run " + runId + " continues.");
        worker.drain();

        assertThat(json(get("/runs/" + runId)).path("status").asString()).isEqualTo("succeeded");
        assertThat(html(page("/console/approvals?status=approved"))).contains(approvalId, "console");
        assertThat(html(page("/console/approvals"))).doesNotContain(approvalId);
    }

    @Test
    void rejectingCancelsTheRunAndDecidingTwiceIsReported() {
        String runId = runFromConsole(workflowWithApproval(), "{}");
        worker.drain();
        String approvalId = pendingApprovalId(runId);

        mvc.post().uri("/console/approvals/" + approvalId + "/reject").session(signedIn()).exchange();
        assertThat(mvc.post().uri("/console/approvals/" + approvalId + "/approve").session(signedIn()))
                .flash().containsKey("error");

        assertThat(json(get("/runs/" + runId)).path("status").asString()).isEqualTo("cancelled");
        assertThat(WORLD.requests()).isEmpty();
    }
}
