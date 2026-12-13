package com.relay.workflow;

import java.util.List;

/** A workflow definition broke one or more rules. Carries every problem found. */
public class InvalidDefinitionException extends RuntimeException {

    private final List<ValidationError> errors;

    public InvalidDefinitionException(List<ValidationError> errors) {
        super(errors.isEmpty() ? "Invalid workflow definition" : errors.getFirst().message());
        this.errors = List.copyOf(errors);
    }

    public InvalidDefinitionException(ValidationError error) {
        this(List.of(error));
    }

    public List<ValidationError> errors() {
        return errors;
    }
}
