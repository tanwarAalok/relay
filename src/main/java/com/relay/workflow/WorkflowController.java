package com.relay.workflow;

import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/workflows")
class WorkflowController {

    private final WorkflowService service;

    WorkflowController(WorkflowService service) {
        this.service = service;
    }

    @GetMapping
    List<WorkflowSummary> list() {
        return service.list().stream().map(WorkflowSummary::from).toList();
    }

    @GetMapping("/{id}")
    WorkflowResponse get(@PathVariable String id) {
        return WorkflowResponse.from(service.get(id));
    }

    /** Creates a draft from a definition in the seed JSON shape. */
    @PostMapping
    ResponseEntity<WorkflowResponse> create(@RequestBody JsonNode definition) {
        Workflow created = service.create(definition);
        return ResponseEntity.created(URI.create("/workflows/" + created.getId()))
                .body(WorkflowResponse.from(created));
    }

    /** Replaces the draft. A published workflow stays runnable until the draft is published. */
    @PutMapping("/{id}")
    WorkflowResponse update(@PathVariable String id, @RequestBody JsonNode definition) {
        return WorkflowResponse.from(service.update(id, definition));
    }

    record ValidationResult(boolean valid, List<ValidationError> errors) {
    }

    /** Checks a definition against the catalog without saving anything (the builder's Validate). */
    @PostMapping("/validate")
    ValidationResult validate(@RequestBody JsonNode definition) {
        List<ValidationError> errors = service.validate(definition);
        return new ValidationResult(errors.isEmpty(), errors);
    }

    /** Deletes the workflow with its run history; 409 while any of its runs is still active. */
    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@PathVariable String id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    /** Validates the draft against the catalog and makes it the runnable definition. */
    @PostMapping("/{id}/publish")
    WorkflowResponse publish(@PathVariable String id) {
        return WorkflowResponse.from(service.publish(id));
    }
}
