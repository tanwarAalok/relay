package com.relay.run;

import com.relay.common.BadRequestException;
import com.relay.common.ConflictException;
import com.relay.common.NotFoundException;
import com.relay.common.UnauthorizedException;
import com.relay.workflow.SecretMasking;
import com.relay.workflow.Workflow;
import com.relay.workflow.WorkflowService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Starts runs and reads them. Triggering only records a QUEUED run with its definition
 * snapshot and returns; execution happens on the worker, never in the request.
 */
@Service
@Transactional
public class RunService {

    private final WorkflowService workflows;
    private final RunRepository runs;
    private final StepRepository steps;

    public RunService(WorkflowService workflows, RunRepository runs, StepRepository steps) {
        this.workflows = workflows;
        this.runs = runs;
        this.steps = steps;
    }

    /** Manual trigger (API, demos, tests). Works for any published workflow, whatever its trigger type. */
    public Run triggerManually(String workflowId, JsonNode input) {
        if (input == null || input.isNull() || input.isMissingNode()) {
            input = JsonNodeFactory.instance.objectNode();
        } else if (!input.isObject()) {
            throw new BadRequestException("invalid_input", "'input' must be a JSON object");
        }
        return start(workflows.get(workflowId), RunTrigger.MANUAL, input);
    }

    /**
     * Webhook trigger. Callers are anonymous apart from the secret, so a workflow that doesn't
     * exist, isn't published, or isn't a webhook workflow all get the same 404: the endpoint
     * doesn't reveal which ids exist. The secret is checked against the published definition.
     */
    public Run triggerFromWebhook(String workflowId, String presentedSecret, JsonNode body) {
        Workflow workflow = workflows.find(workflowId)
                .filter(wf -> wf.publishedDefinition()
                        .map(def -> "webhook".equals(def.path("trigger").path("type").asString(null)))
                        .orElse(false))
                .orElseThrow(() -> new NotFoundException("No webhook for workflow '" + workflowId + "'"));

        String expected = workflow.publishedDefinition().orElseThrow().path("trigger").path("secret").asString("");
        if (presentedSecret == null || !constantTimeEquals(presentedSecret, expected)) {
            throw new UnauthorizedException("invalid_secret", "Missing or invalid X-Relay-Secret header");
        }
        JsonNode input = body == null || body.isMissingNode() || body.isNull() ? JsonNodeFactory.instance.objectNode() : body;
        return start(workflow, RunTrigger.WEBHOOK, input);
    }

    @Transactional(readOnly = true)
    public Run get(String runId) {
        return runs.findById(runId).orElseThrow(() -> new NotFoundException("Run '" + runId + "' not found"));
    }

    /**
     * Cancels a run. Returns the run's status afterwards: CANCELLED, or RUNNING when a worker is
     * executing it and will stop before its next node (the step in flight finishes).
     */
    public RunStatus cancel(String runId) {
        Run run = get(runId);
        if (run.getStatus().isTerminal()) {
            throw new ConflictException("run_already_finished", "Run '" + runId + "' is already " + run.getStatus());
        }
        if (runs.cancelIfIdle(runId) == 1) {
            runs.closePendingApprovals(runId);
            return RunStatus.CANCELLED;
        }
        if (runs.requestCancel(runId) == 1) {
            return RunStatus.RUNNING;
        }
        // it finished between our read and the updates
        throw new ConflictException("run_already_finished", "Run '" + runId + "' has already finished");
    }

    /** The 50 most recent runs, newest first. */
    @Transactional(readOnly = true)
    public List<Run> search(String workflowId, RunStatus status, int limit) {
        return runs.search(workflowId, status, Limit.of(limit));
    }

    public List<Run> recent() {
        return runs.findTop50ByOrderByCreatedAtDesc();
    }

    /** The run with its step trace, read in one transaction so both reflect the same moment. */
    @Transactional(readOnly = true)
    public RunResponse view(String runId) {
        return RunResponse.from(get(runId), steps.findByRunIdOrderBySequence(runId));
    }

    private Run start(Workflow workflow, RunTrigger trigger, JsonNode input) {
        JsonNode published = workflow.publishedDefinition().orElseThrow(() -> new ConflictException(
                "workflow_not_published", "Workflow '" + workflow.getId() + "' has no published definition"));
        // the run executes this copy; it never needs the webhook secret, so it never stores it
        JsonNode snapshot = SecretMasking.withoutSecret(published);
        return runs.save(Run.queued(workflow.getId(), trigger, input, snapshot));
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
