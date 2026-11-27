package com.relay.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class NodeCatalogTests {

    private final NodeCatalog catalog =
            NodeCatalog.load(JsonMapper.builder().build(), Path.of("data/node_catalog.json"));

    @Test
    void loadsAllNodeAndTriggerTypes() {
        assertThat(catalog.nodes().keySet()).containsExactlyInAnyOrder(
                "http_request", "condition", "delay", "notify", "ai", "approval", "order_action");
        assertThat(catalog.triggers().keySet()).containsExactlyInAnyOrder("webhook", "schedule", "manual");
    }

    @Test
    void onlyOrderActionRequiresApproval() {
        assertThat(catalog.nodes().values())
                .filteredOn(NodeType::requiresApproval)
                .extracting(NodeType::type)
                .containsExactly("order_action");
    }

    @Test
    void readsParamsBranchesAndSideEffects() {
        NodeType condition = catalog.nodeType("condition").orElseThrow();
        assertThat(condition.branches()).containsExactly("on_true", "on_false");
        assertThat(condition.params().get("op").allowedValues()).contains("equals", "greater_than");

        NodeType notify = catalog.nodeType("notify").orElseThrow();
        assertThat(notify.sideEffect()).isTrue();
        assertThat(notify.isBranching()).isFalse();
        assertThat(notify.params().get("to").required()).isTrue();
        assertThat(notify.params().get("subject").required()).isFalse();

        assertThat(catalog.triggerType("webhook").orElseThrow().config().get("secret").required()).isTrue();
    }
}
