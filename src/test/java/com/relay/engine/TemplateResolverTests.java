package com.relay.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class TemplateResolverTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final JsonNode CONTEXT = JSON.readTree("""
            {"trigger": {"body": {"amount_usd": 250, "email": "dev@example.com", "tags": ["a", "b"]}},
             "nodes": {"classify": {"output": {"category": "refund_request", "nested": {"id": "x1"}}}}}
            """);

    private static JsonNode resolve(String paramsJson) {
        return TemplateResolver.resolve(JSON.readTree(paramsJson), CONTEXT);
    }

    @Test
    void wholePlaceholderKeepsTheValueType() {
        JsonNode out = resolve("""
                {"left": "{{trigger.body.amount_usd}}", "list": "{{ trigger.body.tags }}"}""");

        assertThat(out.get("left").isNumber()).isTrue();
        assertThat(out.get("left").asInt()).isEqualTo(250);
        assertThat(out.get("list").isArray()).isTrue();
    }

    @Test
    void placeholdersInsideTextAreRenderedAsText() {
        JsonNode out = resolve("""
                {"message": "Expense of ${{trigger.body.amount_usd}} for {{nodes.classify.output.category}}"}""");

        assertThat(out.get("message").asString()).isEqualTo("Expense of $250 for refund_request");
    }

    @Test
    void resolvesNestedParamsAndLeavesPlainValuesAlone() {
        JsonNode out = resolve("""
                {"body": {"id": "{{nodes.classify.output.nested.id}}", "fixed": 3}, "items": ["{{trigger.body.email}}", true]}""");

        assertThat(out.at("/body/id").asString()).isEqualTo("x1");
        assertThat(out.at("/body/fixed").asInt()).isEqualTo(3);
        assertThat(out.at("/items/0").asString()).isEqualTo("dev@example.com");
        assertThat(out.at("/items/1").asBoolean()).isTrue();
    }

    @Test
    void missingValueFailsInsteadOfRenderingBlank() {
        assertThatThrownBy(() -> resolve("""
                {"to": "Hi {{trigger.body.customer_email}}"}"""))
                .isInstanceOf(TemplateResolver.TemplateException.class)
                .hasMessageContaining("trigger.body.customer_email");
        assertThatThrownBy(() -> resolve("""
                {"ref": "{{nodes.not_run_yet.output.id}}"}"""))
                .isInstanceOf(TemplateResolver.TemplateException.class);
    }

    @Test
    void replacementTextIsNotInterpretedAsRegex() {
        JsonNode context = JSON.readTree("""
                {"trigger": {"body": {"note": "costs $5 \\\\ each"}}}""");

        JsonNode out = TemplateResolver.resolve(JSON.readTree("""
                {"m": "Note: {{trigger.body.note}}"}"""), context);

        assertThat(out.get("m").asString()).isEqualTo("Note: costs $5 \\ each");
    }
}
