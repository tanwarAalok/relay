package com.relay.run;

import com.relay.common.BadRequestException;
import com.relay.common.ConflictException;
import com.relay.common.NotFoundException;
import com.relay.workflow.SecretMasking;
import com.relay.workflow.Workflow;
import com.relay.workflow.WorkflowService;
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

    public RunService(WorkflowService workflows, RunRepository runs) {
        this.workflows = workflows;
        this.runs = runs;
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

    @Transactional(readOnly = true)
    public Run get(String runId) {
        return runs.findById(runId).orElseThrow(() -> new NotFoundException("Run '" + runId + "' not found"));
    }

    private Run start(Workflow workflow, RunTrigger trigger, JsonNode input) {
        JsonNode published = workflow.publishedDefinition().orElseThrow(() -> new ConflictException(
                "workflow_not_published", "Workflow '" + workflow.getId() + "' has no published definition"));
        // the run executes this copy; it never needs the webhook secret, so it never stores it
        JsonNode snapshot = SecretMasking.withoutSecret(published);
        return runs.save(Run.queued(workflow.getId(), trigger, input, snapshot));
    }
}
