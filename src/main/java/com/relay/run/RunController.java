package com.relay.run;

import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
class RunController {

    private final RunService service;

    RunController(RunService service) {
        this.service = service;
    }

    /** Body: {@code {"input": {...}}}. Answers 202: the run is queued, not finished. */
    @PostMapping("/workflows/{workflowId}/trigger")
    ResponseEntity<TriggerResponse> trigger(@PathVariable String workflowId,
                                            @RequestBody(required = false) TriggerRequest request) {
        Run run = service.triggerManually(workflowId, request == null ? null : request.input());
        return accepted(run);
    }

    /** 200 when cancelled now; 202 when the worker executing it will stop before its next node. */
    @PostMapping("/runs/{runId}/cancel")
    ResponseEntity<CancelResponse> cancel(@PathVariable String runId) {
        RunStatus status = service.cancel(runId);
        return status == RunStatus.CANCELLED
                ? ResponseEntity.ok(new CancelResponse(runId, status, false))
                : ResponseEntity.accepted().body(new CancelResponse(runId, status, true));
    }

    @GetMapping("/runs/{runId}")
    RunResponse get(@PathVariable String runId) {
        return service.view(runId);
    }

    static ResponseEntity<TriggerResponse> accepted(Run run) {
        return ResponseEntity.accepted()
                .location(URI.create("/runs/" + run.getId()))
                .body(new TriggerResponse(run.getId(), run.getStatus()));
    }

    record TriggerRequest(JsonNode input) {
    }

    record TriggerResponse(String runId, RunStatus status) {
    }

    record CancelResponse(String runId, RunStatus status, boolean cancelRequested) {
    }
}
