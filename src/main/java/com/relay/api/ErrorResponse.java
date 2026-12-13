package com.relay.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.relay.workflow.ValidationError;
import java.util.List;

/**
 * The error body every rejection uses, per the API contract:
 * {@code {"error": {"message": "...", "code": "...", "details": [...]}}}.
 * {@code details} lists every problem when there is more than one (e.g. validation).
 */
public record ErrorResponse(Body error) {

    public static ErrorResponse of(String code, String message) {
        return new ErrorResponse(new Body(message, code, List.of()));
    }

    public static ErrorResponse of(String code, String message, List<ValidationError> details) {
        return new ErrorResponse(new Body(message, code, details));
    }

    public record Body(
            String message,
            String code,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ValidationError> details) {
    }
}
