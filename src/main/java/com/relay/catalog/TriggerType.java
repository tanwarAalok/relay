package com.relay.catalog;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.Map;

/** A trigger type from the catalog (webhook, schedule, manual) and its config fields. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TriggerType(String type, String description, Map<String, ParamSpec> config) {

    public TriggerType {
        config = config == null ? Map.of() : Map.copyOf(config);
    }
}
