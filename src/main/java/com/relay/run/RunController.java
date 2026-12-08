package com.relay.run;

import com.relay.common.BadRequestException;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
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

    /** Newest first. {@code status} is lowercase (queued, running, ...); {@code limit} is 1–200. */
    @GetMapping("/runs")
    List<RunSummary> list(@RequestParam(name = "workflow_id", required = false) String workflowId,
                          @RequestParam(required = false) String status,
                          @RequestParam(defaultValue = "50") int limit) {
        RunStatus parsed = null;
        if (status != null && !status.isBlank()) {
            try {
                parsed = RunStatus.valueOf(status.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new BadRequestException("invalid_status", "Unknown run status '" + status + "'");
            }
        }
        return service.search(workflowId, parsed, Math.clamp(limit, 1, 200)).stream().map(RunSummary::from).toList();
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

    /** A run in a list: no trace, input or snapshot. */
    record RunSummary(String runId, String workflowId, RunStatus status, RunTrigger trigger, String currentNodeId,
                      int stepsExecuted, long aiTokensUsed, String errorCode, Instant createdAt, Instant finishedAt) {

        static RunSummary from(Run r) {
            return new RunSummary(r.getId(), r.getWorkflowId(), r.getStatus(), r.getTrigger(), r.getCurrentNodeId(),
                    r.getStepsExecuted(), r.getAiTokensUsed(), r.getErrorCode(), r.getCreatedAt(), r.getFinishedAt());
        }
    }

    record TriggerRequest(JsonNode input) {
    }

    record TriggerResponse(String runId, RunStatus status) {
    }

    record CancelResponse(String runId, RunStatus status, boolean cancelRequested) {
    }
}
