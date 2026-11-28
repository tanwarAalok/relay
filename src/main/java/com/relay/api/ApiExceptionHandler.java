package com.relay.api;

import com.relay.common.BadRequestException;
import com.relay.common.ConflictException;
import com.relay.common.NotFoundException;
import com.relay.common.UnauthorizedException;
import com.relay.workflow.InvalidDefinitionException;
import com.relay.workflow.ValidationError;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Turns exceptions into the contract's error body. Unexpected errors never leak internals. */
@RestControllerAdvice
class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler
    ResponseEntity<ErrorResponse> notFound(NotFoundException e) {
        return respond(HttpStatus.NOT_FOUND, ErrorResponse.of("not_found", e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<ErrorResponse> unauthorized(UnauthorizedException e) {
        return respond(HttpStatus.UNAUTHORIZED, ErrorResponse.of(e.code(), e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<ErrorResponse> badRequest(BadRequestException e) {
        return respond(HttpStatus.BAD_REQUEST, ErrorResponse.of(e.code(), e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<ErrorResponse> conflict(ConflictException e) {
        return respond(HttpStatus.CONFLICT, ErrorResponse.of(e.code(), e.getMessage()));
    }

    /** The JSON parsed but breaks the rules: top-level code/message is the first problem, details lists all. */
    @ExceptionHandler
    ResponseEntity<ErrorResponse> invalidDefinition(InvalidDefinitionException e) {
        ValidationError first = e.errors().getFirst();
        return respond(HttpStatus.UNPROCESSABLE_CONTENT,
                ErrorResponse.of(first.code(), first.message(), e.errors().size() > 1 ? e.errors() : List.of()));
    }

    @ExceptionHandler
    ResponseEntity<ErrorResponse> concurrentEdit(ObjectOptimisticLockingFailureException e) {
        return respond(HttpStatus.CONFLICT, ErrorResponse.of("concurrent_modification",
                "The resource was changed by another request; reload and try again"));
    }

    @ExceptionHandler
    ResponseEntity<ErrorResponse> unreadableBody(HttpMessageNotReadableException e) {
        return respond(HttpStatus.BAD_REQUEST, ErrorResponse.of("invalid_json", "Request body is missing or is not valid JSON"));
    }

    @ExceptionHandler
    ResponseEntity<ErrorResponse> unsupportedMediaType(HttpMediaTypeNotSupportedException e) {
        return respond(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                ErrorResponse.of("unsupported_media_type", "Content-Type must be application/json"));
    }

    @ExceptionHandler
    ResponseEntity<ErrorResponse> methodNotAllowed(HttpRequestMethodNotSupportedException e) {
        return respond(HttpStatus.METHOD_NOT_ALLOWED, ErrorResponse.of("method_not_allowed", e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<ErrorResponse> noRoute(NoResourceFoundException e) {
        return respond(HttpStatus.NOT_FOUND, ErrorResponse.of("not_found", "No route for " + e.getResourcePath()));
    }

    @ExceptionHandler
    ResponseEntity<ErrorResponse> unexpected(Exception e) {
        log.error("Unhandled error", e);
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, ErrorResponse.of("internal_error", "Unexpected server error"));
    }

    private static ResponseEntity<ErrorResponse> respond(HttpStatus status, ErrorResponse body) {
        return ResponseEntity.status(status).body(body);
    }
}
