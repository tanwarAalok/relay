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

    private MvcTestResult signIn(String token) {
        return mvc.post().uri("/auth/session").contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\": \"" + token + "\"}").exchange();
    }

    private MockHttpSession session() {
        MvcTestResult result = signIn("relay-dev-token");
        assertThat(result).hasStatusOk();
        HttpSession session = result.getRequest().getSession(false);
        assertThat(session).isNotNull();
        return (MockHttpSession) session;
    }

    @Test
    void aWrongTokenDoesNotSignIn() {
        assertThat(signIn("nope")).hasStatus(HttpStatus.UNAUTHORIZED).bodyJson()
                .extractingPath("$.error.code").isEqualTo("invalid_token");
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
