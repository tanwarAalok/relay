package com.relay.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.relay.ApiTestSupport;
import com.relay.engine.RunWorker;
import jakarta.servlet.http.HttpSession;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** What the web app relies on: session sign-in, run listing, the catalog and dry-run validation. */
class WebAppApiTests extends ApiTestSupport {

    @Autowired
    RunWorker worker;

    private MvcTestResult auth(String uri, String username, String password) {
        return mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\": \"%s\", \"password\": \"%s\"}".formatted(username, password)).exchange();
    }

    private static String newUsername() {
        return "user_" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** Signs up a fresh account; the response carries its signed-in session. */
    private MockHttpSession session(String username) {
        MvcTestResult result = auth("/auth/signup", username, "correct horse");
        assertThat(result).hasStatus(HttpStatus.CREATED);
        HttpSession session = result.getRequest().getSession(false);
        assertThat(session).isNotNull();
        return (MockHttpSession) session;
    }

    private MockHttpSession session() {
        return session(newUsername());
    }

    @Test
    void theDemoButtonSignsIntoTheSharedAccount() {
        assertThat(mvc.get().uri("/auth/demo")).hasStatusOk().bodyJson()
                .extractingPath("$.username").isEqualTo("demo");

        MvcTestResult first = mvc.post().uri("/auth/demo").exchange();
        assertThat(first).hasStatusOk().bodyJson().extractingPath("$.username").isEqualTo("demo");
        assertThat(mvc.post().uri("/auth/demo").exchange()).hasStatusOk(); // the account is reused

        HttpSession session = first.getRequest().getSession(false);
        assertThat(mvc.get().uri("/workflows").session((MockHttpSession) session).header("X-Relay-Client", "web"))
                .hasStatusOk();
    }

    @Test
    void anAccountSignsInWithItsPasswordOnly() {
        String username = newUsername();
        session(username);

        assertThat(auth("/auth/session", username.toUpperCase(), "correct horse")).hasStatusOk().bodyJson()
                .extractingPath("$.username").isEqualTo(username);
        assertThat(auth("/auth/session", username, "wrong horse")).hasStatus(HttpStatus.UNAUTHORIZED).bodyJson()
                .extractingPath("$.error.code").isEqualTo("invalid_credentials");
        // an unknown user gets the same answer, so it can't be told apart from a wrong password
        assertThat(auth("/auth/session", newUsername(), "correct horse")).hasStatus(HttpStatus.UNAUTHORIZED).bodyJson()
                .extractingPath("$.error.code").isEqualTo("invalid_credentials");
    }

    @Test
    void signUpRejectsTakenNamesAndWeakInput() {
        String username = newUsername();
        session(username);

        assertThat(auth("/auth/signup", username, "another password")).hasStatus(HttpStatus.CONFLICT).bodyJson()
                .extractingPath("$.error.code").isEqualTo("username_taken");
        assertThat(auth("/auth/signup", "a b", "correct horse")).hasStatus(HttpStatus.BAD_REQUEST).bodyJson()
                .extractingPath("$.error.code").isEqualTo("invalid_username");
        assertThat(auth("/auth/signup", newUsername(), "short")).hasStatus(HttpStatus.BAD_REQUEST).bodyJson()
                .extractingPath("$.error.code").isEqualTo("invalid_password");
        assertThat(auth("/auth/signup", newUsername(), "x".repeat(73))).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void anApprovalRecordsTheSignedInUser() {
        String username = newUsername();
        MockHttpSession session = session(username);
        String id = "wf_who_" + UUID.randomUUID().toString().substring(0, 8);
        post("/workflows", """
                {"id": "%s", "name": "Who", "trigger": {"type": "manual"}, "entry": "gate",
                 "nodes": [{"id": "gate", "type": "approval", "params": {"message": "ok?"}, "next": null}]}
                """.formatted(id));
        post("/workflows/" + id + "/publish", "");
        String runId = json(post("/workflows/" + id + "/trigger", "{}")).path("run_id").asString();
        worker.drain();
        String approvalId = json(get("/runs/" + runId)).at("/steps/0/approval_id").asString();

        // the body can't claim to be someone else
        assertThat(mvc.post().uri("/approvals/" + approvalId + "/approve").session(session)
                .header("X-Relay-Client", "web").contentType(MediaType.APPLICATION_JSON)
                .content("{\"decided_by\": \"the-ceo\"}")).hasStatusOk().bodyJson()
                .extractingPath("$.decided_by").isEqualTo(username);
        worker.drain();
    }

    @Test
    void aSessionWorksOnlyWithTheClientHeader() {
        MockHttpSession session = session();

        // No header: what a cross-site form would send. Rejected even with the cookie.
        assertThat(mvc.get().uri("/workflows").session(session)).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(mvc.get().uri("/workflows").session(session).header("X-Relay-Client", "web")).hasStatusOk();
        assertThat(mvc.get().uri("/auth/session").session(session)).hasStatusOk();
    }

    @Test
    void signingOutEndsTheSession() {
        MockHttpSession session = session();
        assertThat(mvc.delete().uri("/auth/session").session(session)).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(session.isInvalid()).isTrue();
        assertThat(mvc.get().uri("/auth/session")).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void runsAreListedNewestFirstAndFilterable() {
        String id = "wf_list_" + UUID.randomUUID().toString().substring(0, 8);
        post("/workflows", """
                {"id": "%s", "name": "List", "trigger": {"type": "manual"}, "entry": "hello",
                 "nodes": [{"id": "hello", "type": "notify",
                            "params": {"channel": "chat", "to": "#ops", "message": "hi"}, "next": null}]}
                """.formatted(id));
        post("/workflows/" + id + "/publish", "");
        String first = json(post("/workflows/" + id + "/trigger", "{}")).path("run_id").asString();
        worker.drain();
        String second = json(post("/workflows/" + id + "/trigger", "{}")).path("run_id").asString();

        assertThat(get("/runs?workflow_id=" + id)).bodyJson().extractingPath("$[*].run_id").asArray()
                .containsExactly(second, first);
        assertThat(get("/runs?workflow_id=" + id + "&status=succeeded")).bodyJson()
                .extractingPath("$[*].run_id").asArray().containsExactly(first);
        assertThat(get("/runs?workflow_id=" + id + "&limit=1")).bodyJson()
                .extractingPath("$[*].run_id").asArray().containsExactly(second);
        assertThat(get("/runs?status=sideways")).hasStatus(HttpStatus.BAD_REQUEST);
        worker.drain();
    }

    @Test
    void deletingAWorkflowRemovesItsRunsButNotWhileOneIsActive() {
        String id = "wf_delete_" + UUID.randomUUID().toString().substring(0, 8);
        post("/workflows", """
                {"id": "%s", "name": "Delete me", "trigger": {"type": "manual"}, "entry": "gate",
                 "nodes": [{"id": "gate", "type": "approval", "params": {"message": "ok?"}, "next": null}]}
                """.formatted(id));
        post("/workflows/" + id + "/publish", "");
        String runId = json(post("/workflows/" + id + "/trigger", "{}")).path("run_id").asString();
        worker.drain(); // now waiting for approval, with an approval row

        assertThat(delete("/workflows/" + id)).hasStatus(HttpStatus.CONFLICT).bodyJson()
                .extractingPath("$.error.code").isEqualTo("workflow_has_active_runs");

        assertThat(post("/runs/" + runId + "/cancel", "")).hasStatusOk();
        assertThat(delete("/workflows/" + id)).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(get("/workflows/" + id)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(get("/runs/" + runId)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(delete("/workflows/" + id)).hasStatus(HttpStatus.NOT_FOUND);
    }

    private MvcTestResult delete(String uri) {
        return mvc.delete().uri(uri).header("Authorization", "Bearer relay-dev-token").exchange();
    }

    @Test
    void theCatalogIsPublishedForBuilders() {
        assertThat(get("/catalog")).hasStatusOk().bodyJson()
                .extractingPath("$.nodes.condition.branches").asArray().containsExactly("on_true", "on_false");
    }

    @Test
    void validateChecksWithoutSaving() {
        assertThat(post("/workflows/validate", """
                {"id": "wf_never_saved", "name": "x", "trigger": {"type": "manual"}, "entry": "a",
                 "nodes": [{"id": "a", "type": "teleport", "params": {}, "next": null}]}
                """)).hasStatusOk().bodyJson().satisfies(json -> {
            assertThat(json).extractingPath("$.valid").isEqualTo(false);
            assertThat(json).extractingPath("$.errors[*].code").asArray().contains("invalid_node_type");
        });
        assertThat(get("/workflows/wf_never_saved")).hasStatus(HttpStatus.NOT_FOUND);
    }
}
