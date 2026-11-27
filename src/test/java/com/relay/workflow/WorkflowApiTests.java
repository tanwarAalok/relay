package com.relay.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.relay.TestcontainersConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class WorkflowApiTests {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    WorkflowRepository workflows;

    /** Each test uses its own id: the database is shared across tests. */
    private static String newId() {
        return "wf_test_" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String definition(String id, String message) {
        return """
                {"id": "%s", "name": "Test", "trigger": {"type": "manual"}, "entry": "hello",
                 "limits": {"max_steps": 5},
                 "nodes": [{"id": "hello", "type": "notify",
                            "params": {"channel": "chat", "to": "#ops", "message": "%s"}, "next": null}]}
                """.formatted(id, message);
    }

    private MvcTestResult post(String uri, String body) {
        return mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    private MvcTestResult put(String uri, String body) {
        return mvc.put().uri(uri).contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    @Test
    void listsSeedWorkflowsAsPublished() {
        assertThat(mvc.get().uri("/workflows").exchange())
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$[?(@.id == 'wf_expense_approval')].status")
                .asArray().containsExactly("published");
    }

    @Test
    void createThenPublish() {
        String id = newId();

        assertThat(post("/workflows", definition(id, "hi")))
                .hasStatus(HttpStatus.CREATED)
                .hasHeader("Location", "/workflows/" + id)
                .bodyJson()
                .satisfies(json -> {
                    assertThat(json).extractingPath("$.status").isEqualTo("draft");
                    assertThat(json).extractingPath("$.has_draft").isEqualTo(true);
                });

        assertThat(post("/workflows/" + id + "/publish", ""))
                .hasStatusOk()
                .bodyJson()
                .satisfies(json -> {
                    assertThat(json).extractingPath("$.status").isEqualTo("published");
                    assertThat(json).extractingPath("$.has_draft").isEqualTo(false);
                    assertThat(json).extractingPath("$.published_definition.nodes[0].params.message").isEqualTo("hi");
                });
    }

    @Test
    void editingAPublishedWorkflowKeepsItRunnableUntilRepublished() {
        String id = newId();
        post("/workflows", definition(id, "v1"));
        post("/workflows/" + id + "/publish", "");

        assertThat(put("/workflows/" + id, definition(id, "v2")))
                .hasStatusOk()
                .bodyJson()
                .satisfies(json -> {
                    assertThat(json).extractingPath("$.status").isEqualTo("published");
                    assertThat(json).extractingPath("$.has_draft").isEqualTo(true);
                    assertThat(json).extractingPath("$.published_definition.nodes[0].params.message").isEqualTo("v1");
                    assertThat(json).extractingPath("$.draft_definition.nodes[0].params.message").isEqualTo("v2");
                });

        assertThat(post("/workflows/" + id + "/publish", ""))
                .bodyJson()
                .extractingPath("$.published_definition.nodes[0].params.message").isEqualTo("v2");
    }

    @Test
    void publishRejectsTheSmokeTestsBrokenDefinitions() {
        String[][] cases = {
                {"invalid_node_type", """
                        {"id": "n1", "type": "teleport", "params": {}, "next": null}"""},
                {"missing_param", """
                        {"id": "n1", "type": "notify", "params": {"channel": "chat"}, "next": null}"""},
                {"dangling_reference", """
                        {"id": "n1", "type": "delay", "params": {"seconds": 1}, "next": "ghost"}"""},
        };
        for (String[] c : cases) {
            String id = newId();
            String bad = """
                    {"id": "%s", "name": "bad", "trigger": {"type": "manual"}, "entry": "n1", "nodes": [%s]}
                    """.formatted(id, c[1]);

            assertThat(post("/workflows", bad)).hasStatus(HttpStatus.CREATED); // drafts may be incomplete
            assertThat(post("/workflows/" + id + "/publish", ""))
                    .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                    .bodyJson()
                    .extractingPath("$.error.code").isEqualTo(c[0]);
        }
    }

    @Test
    void publishReportsEveryProblemInDetails() {
        String id = newId();
        post("/workflows", """
                {"id": "%s", "name": "bad", "trigger": {"type": "manual"}, "entry": "nowhere",
                 "nodes": [{"id": "n1", "type": "teleport", "params": {}, "next": null}]}
                """.formatted(id));

        assertThat(post("/workflows/" + id + "/publish", ""))
                .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                .bodyJson()
                .extractingPath("$.error.details[*].code")
                .asArray().containsExactlyInAnyOrder("invalid_node_type", "invalid_entry");
    }

    @Test
    void rejectsDuplicateIds() {
        String id = newId();
        post("/workflows", definition(id, "hi"));

        assertThat(post("/workflows", definition(id, "again")))
                .hasStatus(HttpStatus.CONFLICT)
                .bodyJson().extractingPath("$.error.code").isEqualTo("workflow_exists");
    }

    @Test
    void rejectsIdMismatchOnUpdate() {
        String id = newId();
        post("/workflows", definition(id, "hi"));

        assertThat(put("/workflows/" + id, definition("wf_other", "hi")))
                .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                .bodyJson().extractingPath("$.error.code").isEqualTo("id_mismatch");
    }

    @Test
    void webhookSecretsAreMaskedInResponses() {
        assertThat(mvc.get().uri("/workflows/wf_expense_approval").exchange())
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.published_definition.trigger.secret").isEqualTo(SecretMasking.MASK);
    }

    @Test
    void sendingTheMaskBackKeepsTheRealSecret() {
        String id = newId();
        String withSecret = """
                {"id": "%s", "name": "Hook", "trigger": {"type": "webhook", "secret": "%s"}, "entry": "hello",
                 "nodes": [{"id": "hello", "type": "delay", "params": {"seconds": 1}, "next": null}]}
                """;
        post("/workflows", withSecret.formatted(id, "whsec_real"));

        // a client edits what it read: the secret it holds is the mask
        assertThat(put("/workflows/" + id, withSecret.formatted(id, SecretMasking.MASK))).hasStatusOk();

        String stored = workflows.findById(id).orElseThrow()
                .draftDefinition().orElseThrow().path("trigger").path("secret").asString();
        assertThat(stored).isEqualTo("whsec_real");
    }

    @Test
    void unknownWorkflowIs404() {
        assertThat(mvc.get().uri("/workflows/wf_nope").exchange())
                .hasStatus(HttpStatus.NOT_FOUND)
                .bodyJson().extractingPath("$.error.code").isEqualTo("not_found");
    }

    @Test
    void malformedJsonIs400() {
        assertThat(post("/workflows", "{not json"))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson().extractingPath("$.error.code").isEqualTo("invalid_json");
    }
}
