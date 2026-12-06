package com.relay.console;

import static org.assertj.core.api.Assertions.assertThat;

import com.relay.ApiTestSupport;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** The builder page and the session-authenticated JSON endpoints it calls. */
class BuilderTests extends ApiTestSupport {

    private static MockHttpSession signedIn() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(ConsoleSecurity.SIGNED_IN, true);
        return session;
    }

    private MvcTestResult builderGet(String uri) {
        return mvc.get().uri(uri).session(signedIn()).exchange();
    }

    private MvcTestResult builderPost(String uri, String json) {
        return mvc.post().uri(uri).session(signedIn()).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }

    private static String body(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private static String definition(String id, String extraNode) {
        return """
                {"id": "%s", "name": "Built", "trigger": {"type": "manual"}, "entry": "hello",
                 "layout": {"hello": {"x": 10, "y": 20}},
                 "nodes": [{"id": "hello", "type": "notify",
                            "params": {"channel": "chat", "to": "#ops", "message": "hi"}, "next": %s}%s]}
                """.formatted(id, extraNode.isEmpty() ? "null" : "\"bye\"", extraNode);
    }

    @Test
    void theBuilderPageMountsTheAppWithAHashedBundle() {
        String html = body(builderGet("/console/workflows/new"));
        assertThat(html).contains("id=\"builder\"").doesNotContain("data-workflow-id"); // empty: a new workflow
        assertThat(html).containsPattern("/console/builder/builder-[0-9a-f]{32}\\.js");

        assertThat(body(builderGet("/console/workflows/wf_expense_approval/edit")))
                .contains("data-workflow-id=\"wf_expense_approval\"");
        assertThat(builderGet("/console/workflows/wf_nope/edit")).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void theBuilderApiNeedsAConsoleSessionNotTheBearerToken() {
        assertThat(mvc.get().uri("/console/api/catalog")).hasStatus(HttpStatus.FOUND);
        assertThat(get("/console/api/catalog")).hasStatus(HttpStatus.FOUND); // bearer header alone

        assertThat(builderGet("/console/api/catalog")).hasStatusOk().bodyJson()
                .extractingPath("$.nodes.condition.branches").asArray().containsExactly("on_true", "on_false");
    }

    @Test
    void validateReportsEveryProblemWithoutSaving() {
        String id = "wf_built_" + UUID.randomUUID().toString().substring(0, 8);
        String broken = definition(id, """
                , {"id": "bye", "type": "teleport", "params": {}, "next": "nowhere"}""");

        assertThat(builderPost("/console/api/workflows/validate", broken)).hasStatusOk().bodyJson()
                .satisfies(json -> {
                    assertThat(json).extractingPath("$.valid").isEqualTo(false);
                    assertThat(json).extractingPath("$.errors[*].code").asArray().contains("invalid_node_type");
                });
        assertThat(get("/workflows/" + id)).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void aWorkflowBuiltOnTheCanvasCanBeSavedAndPublishedWithItsLayout() {
        String id = "wf_built_" + UUID.randomUUID().toString().substring(0, 8);

        assertThat(builderPost("/console/api/workflows/validate", definition(id, ""))).bodyJson()
                .extractingPath("$.valid").isEqualTo(true);
        assertThat(builderPost("/console/api/workflows", definition(id, ""))).hasStatus(HttpStatus.CREATED);
        assertThat(mvc.put().uri("/console/api/workflows/" + id).session(signedIn())
                .contentType(MediaType.APPLICATION_JSON).content(definition(id, """
                        , {"id": "bye", "type": "notify", "params": {"channel": "chat", "to": "#ops", "message": "bye"}, "next": null}""")))
                .hasStatusOk();
        assertThat(mvc.post().uri("/console/api/workflows/" + id + "/publish").session(signedIn())).hasStatusOk();

        assertThat(get("/workflows/" + id)).bodyJson().satisfies(json -> {
            assertThat(json).extractingPath("$.status").isEqualTo("published");
            assertThat(json).extractingPath("$.published_definition.nodes[0].next").isEqualTo("bye");
            assertThat(json).extractingPath("$.published_definition.layout.hello.x").isEqualTo(10);
        });
    }

    @Test
    void publishingAnInvalidDraftReturnsTheErrors() {
        String id = "wf_built_" + UUID.randomUUID().toString().substring(0, 8);
        builderPost("/console/api/workflows", definition(id, "").replace("\"entry\": \"hello\"", "\"entry\": \"gone\""));

        assertThat(mvc.post().uri("/console/api/workflows/" + id + "/publish").session(signedIn()))
                .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT).bodyJson()
                .extractingPath("$.error.code").isEqualTo("invalid_entry"); // one problem: no details list
    }

    @Test
    void writesMustBeJsonSoAPlainCrossSiteFormCannotCallThem() {
        assertThat(mvc.post().uri("/console/api/workflows").session(signedIn())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).content("id=wf_x"))
                .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    }

    @Test
    void webhookSecretsStayMaskedInTheBuilder() {
        String id = "wf_built_" + UUID.randomUUID().toString().substring(0, 8);
        builderPost("/console/api/workflows", definition(id, "")
                .replace("{\"type\": \"manual\"}", "{\"type\": \"webhook\", \"secret\": \"s3cret-value\"}"));

        String json = body(builderGet("/console/api/workflows/" + id));
        assertThat(json).doesNotContain("s3cret-value").contains("********");
    }
}
