package com.relay.catalog;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import tools.jackson.databind.json.JsonMapper;

/**
 * The registry of node and trigger types a workflow may use (data/node_catalog.json).
 * Static configuration: loaded once at startup and kept in memory.
 */
public record NodeCatalog(Map<String, NodeType> nodes, Map<String, TriggerType> triggers) {

    public NodeCatalog {
        nodes = Map.copyOf(nodes);
        triggers = Map.copyOf(triggers);
    }

    public static NodeCatalog load(JsonMapper jsonMapper, Path file) {
        CatalogFile parsed = jsonMapper.readValue(file.toFile(), CatalogFile.class);
        return new NodeCatalog(
                index(parsed.nodes(), NodeType::type),
                index(parsed.triggers(), TriggerType::type));
    }

    public Optional<NodeType> nodeType(String type) {
        return Optional.ofNullable(nodes.get(type));
    }

    public Optional<TriggerType> triggerType(String type) {
        return Optional.ofNullable(triggers.get(type));
    }

    private static <T> Map<String, T> index(List<T> items, Function<T, String> key) {
        return items.stream().collect(Collectors.toUnmodifiableMap(key, Function.identity()));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CatalogFile(List<TriggerType> triggers, List<NodeType> nodes) {
    }
}
