package com.relay.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.relay.ai.TokenUsage;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class NodeExecutorTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final FakeWorld WORLD = new FakeWorld();
    private final NodeExecutor executor = new NodeExecutor(WORLD.url() + "/", JSON, null); // ai nodes: AiStepTests

    @BeforeEach
    void reset() {
        WORLD.reset();
    }

    @AfterAll
    static void stop() {
        WORLD.close();
    }

    private NodeOutcome run(String node, String input) {
        return executor.execute(JSON.readTree(node), JSON.readTree(input), "run_1:n1:1", new TokenUsage());
    }

    private static final String CONDITION = """
            {"id": "c", "type": "condition", "on_true": "yes", "on_false": "no"}""";

    @Test
    void conditionComparesNumbersNumericallyAndRoutes() {
        // "9" > "100" as text, but not as numbers
        NodeOutcome outcome = run(CONDITION, """
                {"left": 9, "op": "greater_than", "right": "100"}""");

        assertThat(outcome.output().get("result").asBoolean()).isFalse();
        assertThat(outcome.nextNodeId()).isEqualTo("no");
        assertThat(run(CONDITION, """
                {"left": 250, "op": "greater_than", "right": "100"}""").nextNodeId()).isEqualTo("yes");
    }

    @Test
    void conditionTextOperators() {
        assertThat(run(CONDITION, """
                {"left": "refund_request", "op": "equals", "right": "refund_request"}""").nextNodeId()).isEqualTo("yes");
        assertThat(run(CONDITION, """
                {"left": "processing", "op": "not_equals", "right": "shipped"}""").nextNodeId()).isEqualTo("yes");
        assertThat(run(CONDITION, """
                {"left": "hello world", "op": "contains", "right": "world"}""").nextNodeId()).isEqualTo("yes");
    }

    @Test
    void numericComparisonOfNonNumbersFailsClearly() {
        assertThatThrownBy(() -> run(CONDITION, """
                {"left": "abc", "op": "less_than", "right": "5"}"""))
                .isInstanceOf(NodeFailure.class)
                .hasMessageContaining("needs numbers");
    }

    @Test
    void delayAsksTheEngineToWait() {
        NodeOutcome outcome = run("""
                {"id": "d", "type": "delay", "next": "after"}""", """
                {"seconds": 1.5}""");

        assertThat(outcome).isEqualTo(new NodeOutcome.Wait(outcome.output(), "after", Duration.ofMillis(1500)));
    }

    @Test
    void notifySendsEmailWithTheIdempotencyKey() {
        NodeOutcome outcome = run("""
                {"id": "n1", "type": "notify", "next": null}""", """
                {"channel": "email", "to": "a@example.com", "subject": "Hi", "message": "Hello"}""");

        assertThat(outcome.nextNodeId()).isNull();
        assertThat(outcome.output().get("delivered").asBoolean()).isTrue();
        FakeWorld.Request sent = WORLD.requests().getFirst();
        assertThat(sent.path()).isEqualTo("/email/send");
        assertThat(sent.idempotencyKey()).isEqualTo("run_1:n1:1");
        assertThat(JSON.readTree(sent.body()).get("to").asString()).isEqualTo("a@example.com");
    }

    @Test
    void notifyChatPutsTheTargetInChannel() {
        run("""
                {"id": "n1", "type": "notify"}""", """
                {"channel": "chat", "to": "#ops", "message": "Hello"}""");

        JsonNode body = JSON.readTree(WORLD.requests().getFirst().body());
        assertThat(WORLD.requests().getFirst().path()).isEqualTo("/chat/message");
        assertThat(body.get("channel").asString()).isEqualTo("#ops");
    }

    @Test
    void httpGetHasNoIdempotencyKeyAndReturnsStatusAndBody() {
        NodeOutcome outcome = run("""
                {"id": "h", "type": "http_request", "next": "x"}""", """
                {"method": "GET", "url": "%s/orders/ord_2001"}""".formatted(WORLD.url()));

        assertThat(outcome.output().get("status").asInt()).isEqualTo(200);
        assertThat(outcome.output().at("/body/status").asString()).isEqualTo("processing");
        assertThat(WORLD.requests().getFirst().idempotencyKey()).isNull();
    }

    @Test
    void serverErrorsAreRetryableAndClientErrorsAreNot() {
        WORLD.failNext(1);
        assertThatThrownBy(() -> run("""
                {"id": "n1", "type": "notify"}""", """
                {"channel": "chat", "to": "#ops", "message": "x"}"""))
                .isInstanceOfSatisfying(NodeFailure.class, f -> assertThat(f.retryable()).isTrue());

        assertThatThrownBy(() -> run("""
                {"id": "h", "type": "http_request"}""", """
                {"method": "POST", "url": "%s/nope", "body": {}}""".formatted(WORLD.url())))
                .isInstanceOfSatisfying(NodeFailure.class, f -> {
                    assertThat(f.retryable()).isFalse();
                    assertThat(f.code()).isEqualTo("http_404");
                });
    }

    @Test
    void unreachableHostIsRetryable() {
        assertThatThrownBy(() -> run("""
                {"id": "h", "type": "http_request"}""", """
                {"method": "GET", "url": "http://127.0.0.1:1/x"}"""))
                .isInstanceOfSatisfying(NodeFailure.class, f -> assertThat(f.retryable()).isTrue());
    }

    @Test
    void orderActionPostsToTheOrderWithTheIdempotencyKey() {
        NodeOutcome outcome = run("""
                {"id": "o", "type": "order_action", "next": null}""", """
                {"action": "refund", "order_id": "ord_2002", "amount_usd": 20}""");

        FakeWorld.Request sent = WORLD.requests().getFirst();
        assertThat(sent.path()).isEqualTo("/orders/ord_2002/refund");
        assertThat(sent.idempotencyKey()).isEqualTo("run_1:n1:1");
        assertThat(JSON.readTree(sent.body()).get("amount_usd").asInt()).isEqualTo(20);
        assertThat(outcome.output().get("reference_id").asString()).startsWith("ref_");
    }

    @Test
    void orderIdFromUserInputCannotChangeThePath() {
        // a templated order id like this could otherwise reach /admin/reset
        run("""
                {"id": "o", "type": "order_action"}""", """
                {"action": "replacement", "order_id": "x/../../admin/reset"}""");

        // the whole id stays one path segment of the orders endpoint
        assertThat(WORLD.requests()).singleElement().extracting(FakeWorld.Request::path).isEqualTo("/orders/x%2F..%2F..%2Fadmin%2Freset/replacement");
    }

    @Test
    void unknownNodeTypeFailsWithoutCallingAnything() {
        assertThatThrownBy(() -> run("""
                {"id": "a", "type": "teleport"}""", """
                {}"""))
                .isInstanceOfSatisfying(NodeFailure.class, f -> assertThat(f.code()).isEqualTo("node_type_not_supported"));
        assertThat(WORLD.requests()).isEmpty();
    }
}
