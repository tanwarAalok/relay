package com.relay.run;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** A run as the API shows it, with its step trace in execution order. */
public record RunResponse(
        String runId,
        String workflowId,
        RunStatus status,
        RunTrigger trigger,
        JsonNode input,
        String currentNodeId,
        int stepsExecuted,
        int maxSteps,
        long aiTokensUsed,
        @JsonInclude(JsonInclude.Include.NON_NULL) Error error,
        List<StepView> steps,
        JsonNode definitionSnapshot,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt) {

    /** Why the run failed, e.g. step_cap_exceeded. */
    public record Error(String code, String message) {
    }

    public record StepView(
            int sequence,
            String nodeId,
            String nodeType,
            String status,
            int attempts,
            JsonNode input,
            JsonNode output,
            @JsonInclude(JsonInclude.Include.NON_NULL) Error error,
            String idempotencyKey,
            @JsonInclude(JsonInclude.Include.NON_NULL) String approvalId,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer inputTokens,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer outputTokens,
            Instant startedAt,
            Instant finishedAt,
            Long durationMs) {

        static StepView from(Step s) {
            return new StepView(
                    s.getSequence(),
                    s.getNodeId(),
                    s.getNodeType(),
                    s.getStatus().name().toLowerCase(),
                    s.getAttempts(),
                    s.getInput(),
                    s.getOutput(),
                    s.getErrorCode() == null ? null : new Error(s.getErrorCode(), s.getErrorMessage()),
                    s.getIdempotencyKey(),
                    s.getApprovalId(),
                    s.getInputTokens(),
                    s.getOutputTokens(),
                    s.getStartedAt(),
                    s.getFinishedAt(),
                    s.getFinishedAt() == null ? null : Duration.between(s.getStartedAt(), s.getFinishedAt()).toMillis());
        }
    }

    static RunResponse from(Run run, List<Step> steps) {
        return new RunResponse(
                run.getId(),
                run.getWorkflowId(),
                run.getStatus(),
                run.getTrigger(),
                run.getInput(),
                run.getCurrentNodeId(),
                run.getStepsExecuted(),
                run.maxSteps(),
                run.getAiTokensUsed(),
                run.getErrorCode() == null ? null : new Error(run.getErrorCode(), run.getErrorMessage()),
                steps.stream().map(StepView::from).toList(),
                run.getDefinitionSnapshot(),
                run.getCreatedAt(),
                run.getStartedAt(),
                run.getFinishedAt());
    }
}
