package com.relay.console;

import com.relay.catalog.NodeCatalog;
import com.relay.workflow.ValidationError;
import com.relay.workflow.WorkflowResponse;
import com.relay.workflow.WorkflowService;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * JSON endpoints for the workflow builder, authenticated by the console session (so no token
 * sits in browser JavaScript). Writes accept only application/json: a cross-site page can't send
 * that without a CORS preflight, and the SameSite=Strict cookie isn't sent cross-site anyway.
 * Same services, validation and error body as the public API.
 */
@RestController
@RequestMapping("/console/api")
class BuilderApiController {

    record ValidationResult(boolean valid, List<ValidationError> errors) {
    }

    private final WorkflowService workflows;
    private final NodeCatalog catalog;

    BuilderApiController(WorkflowService workflows, NodeCatalog catalog) {
        this.workflows = workflows;
        this.catalog = catalog;
    }

    @GetMapping("/catalog")
    NodeCatalog catalog() {
        return catalog;
    }

    @GetMapping("/workflows/{id}")
    WorkflowResponse get(@PathVariable String id) {
        return WorkflowResponse.from(workflows.get(id));
    }

    @PostMapping(path = "/workflows/validate", consumes = MediaType.APPLICATION_JSON_VALUE)
    ValidationResult validate(@RequestBody JsonNode definition) {
        List<ValidationError> errors = workflows.validate(definition);
        return new ValidationResult(errors.isEmpty(), errors);
    }

    @PostMapping(path = "/workflows", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    WorkflowResponse create(@RequestBody JsonNode definition) {
        return WorkflowResponse.from(workflows.create(definition));
    }

    @PutMapping(path = "/workflows/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    WorkflowResponse saveDraft(@PathVariable String id, @RequestBody JsonNode definition) {
        return WorkflowResponse.from(workflows.update(id, definition));
    }

    @PostMapping("/workflows/{id}/publish")
    WorkflowResponse publish(@PathVariable String id) {
        return WorkflowResponse.from(workflows.publish(id));
    }
}
