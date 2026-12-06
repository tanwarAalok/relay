package com.relay.catalog;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import java.util.List;

/** One parameter of a node or trigger type, as declared in the catalog. Absent flags mean false. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ParamSpec(
        String type,
        @JsonSetter(nulls = Nulls.AS_EMPTY) boolean required,
        @JsonSetter(nulls = Nulls.AS_EMPTY) boolean templatable,
        @JsonProperty("enum") List<String> allowedValues,
        String description) {

    public ParamSpec {
        allowedValues = allowedValues == null ? List.of() : List.copyOf(allowedValues);
    }
}
