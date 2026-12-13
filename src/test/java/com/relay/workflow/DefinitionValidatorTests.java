package com.relay.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.relay.catalog.NodeCatalog;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class DefinitionValidatorTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final NodeCatalog CATALOG = NodeCatalog.load(JSON, Path.of("data/node_catalog.json"));

    private final DefinitionValidator validator = new DefinitionValidator(CATALOG);

    /** A valid two-node workflow; each test breaks one thing about it. */
    private static ObjectNode validDefinition() {
        return (ObjectNode) JSON.readTree("""
                {
                  "id": "wf_test", "name": "Test",
                  "trigger": {"type": "manual"},
                  "entry": "check",
                  "limits": {"max_steps": 10},
                  "nodes": [
                    {"id": "check", "type": "condition",
                     "params": {"left": "{{trigger.body.amount}}", "op": "greater_than", "right": "100"},
                     "on_true": "tell", "on_false": "tell"},
                    {"id": "tell", "type": "notify",
                     "params": {"channel": "chat", "to": "#ops", "message": "hi"},
                     "next": null}
                  ]
                }
                """);
    }

    private List<String> codes(JsonNode definition) {
        return validator.validate(definition).stream().map(ValidationError::code).toList();
    }

    private static ObjectNode node(ObjectNode definition, int index) {
        return (ObjectNode) definition.get("nodes").get(index);
    }

    @Test
    void acceptsAValidDefinition() {
        assertThat(validator.validate(validDefinition())).isEmpty();
    }

    @Test
    void acceptsAllSeedWorkflowsIncludingLoops() {
        JsonNode seeds = JSON.readTree(Path.of("data/seed_workflows.json").toFile()).get("workflows");
        for (JsonNode seed : seeds) {
            assertThat(validator.validate(seed)).as(seed.get("id").asString()).isEmpty();
        }
    }

    // --- the three cases the smoke test sends ---

    @Test
    void rejectsUnknownNodeType() {
        ObjectNode def = validDefinition();
        node(def, 1).put("type", "teleport");

        assertThat(validator.validate(def)).containsExactly(
                new ValidationError("invalid_node_type", "Node 'tell' has unknown type 'teleport'"));
    }

    @Test
    void rejectsMissingRequiredParam() {
        ObjectNode def = validDefinition();
        ((ObjectNode) node(def, 1).get("params")).remove("to");

        assertThat(validator.validate(def)).containsExactly(
                new ValidationError("missing_param", "Node 'tell' (notify) is missing required param 'to'"));
    }

    @Test
    void rejectsReferenceToNonexistentNode() {
        ObjectNode def = validDefinition();
        node(def, 1).put("next", "ghost");

        assertThat(validator.validate(def)).containsExactly(
                new ValidationError("dangling_reference", "Node 'tell' next points to nonexistent node 'ghost'"));
    }

    // --- other structural rules ---

    @Test
    void rejectsEntryPointingNowhere() {
        ObjectNode def = validDefinition();
        def.put("entry", "nope");

        assertThat(codes(def)).containsExactly("invalid_entry");
    }

    @Test
    void allowsBackwardJumps() {
        ObjectNode def = validDefinition();
        node(def, 1).put("next", "check"); // tell -> check -> tell -> ... bounded by max_steps at runtime

        assertThat(validator.validate(def)).isEmpty();
    }

    @Test
    void conditionNeedsBothBranchesAndNoNext() {
        ObjectNode def = validDefinition();
        node(def, 0).remove("on_false");
        node(def, 0).put("next", "tell");

        assertThat(codes(def)).containsExactlyInAnyOrder("invalid_edges", "invalid_edges");
    }

    @Test
    void nonBranchingNodeCannotHaveBranches() {
        ObjectNode def = validDefinition();
        node(def, 1).put("on_true", "check");

        assertThat(codes(def)).containsExactly("invalid_edges");
    }

    @Test
    void rejectsDuplicateNodeIds() {
        ObjectNode def = validDefinition();
        node(def, 1).put("id", "check");

        assertThat(codes(def)).contains("duplicate_node_id");
    }

    @Test
    void checksParamTypesEnumsAndUnknownParams() {
        ObjectNode def = validDefinition();
        ObjectNode params = (ObjectNode) node(def, 1).get("params");
        params.put("channel", "pigeon");   // not in enum
        params.put("message", 42);         // must be a string
        params.put("mesage", "typo");      // unknown param

        assertThat(codes(def)).containsExactlyInAnyOrder("invalid_param", "invalid_param", "invalid_param");
    }

    @Test
    void enumParamMayBeATemplate() {
        ObjectNode def = validDefinition();
        ((ObjectNode) node(def, 0).get("params")).put("op", "{{trigger.body.op}}");

        assertThat(validator.validate(def)).isEmpty();
    }

    @Test
    void webhookTriggerNeedsASecret() {
        ObjectNode def = validDefinition();
        ((ObjectNode) def.get("trigger")).put("type", "webhook");

        assertThat(validator.validate(def)).containsExactly(
                new ValidationError("invalid_trigger", "Trigger 'webhook' is missing required field 'secret'"));
    }

    @Test
    void rejectsNonPositiveStepCap() {
        ObjectNode def = validDefinition();
        ((ObjectNode) def.get("limits")).put("max_steps", 0);

        assertThat(codes(def)).containsExactly("invalid_limits");
    }

    @Test
    void reportsEveryProblemAtOnce() {
        ObjectNode def = validDefinition();
        def.remove("name");
        node(def, 0).put("type", "teleport");
        node(def, 1).put("next", "ghost");

        assertThat(codes(def)).containsExactlyInAnyOrder("invalid_definition", "invalid_node_type", "dangling_reference");
    }

    @Test
    void rejectsNonObjectInput() {
        assertThat(codes(JSON.readTree("[1, 2]"))).containsExactly("invalid_definition");
    }
}
