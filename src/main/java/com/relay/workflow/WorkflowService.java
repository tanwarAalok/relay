package com.relay.workflow;

import com.relay.common.ConflictException;
import com.relay.common.NotFoundException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Workflow lifecycle: create and edit drafts, publish after full validation.
 *
 * <p>Drafts only need an id and a name, so work in progress can be saved; the complete
 * catalog validation runs at publish time, the gate to becoming runnable.
 */
@Service
@Transactional
public class WorkflowService {

    /** Ids appear in URLs (/workflows/{id}, /hooks/{id}), so keep them URL-safe. */
    private static final Pattern ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,100}");

    private final WorkflowRepository workflows;
    private final DefinitionValidator validator;

    public WorkflowService(WorkflowRepository workflows, DefinitionValidator validator) {
        this.workflows = workflows;
        this.validator = validator;
    }

    @Transactional(readOnly = true)
    public List<Workflow> list() {
        return workflows.findAll(Sort.by("id"));
    }

    @Transactional(readOnly = true)
    public Optional<Workflow> find(String id) {
        return workflows.findById(id);
    }

    @Transactional(readOnly = true)
    public Workflow get(String id) {
        return workflows.findById(id)
                .orElseThrow(() -> new NotFoundException("Workflow '" + id + "' not found"));
    }

    public Workflow create(JsonNode definition) {
        requireDraftShape(definition);
        String id = definition.get("id").asString();
        if (workflows.existsById(id)) {
            throw new ConflictException("workflow_exists", "Workflow '" + id + "' already exists");
        }
        return workflows.save(Workflow.newDraft(definition));
    }

    /** Saves a new draft. A published workflow keeps serving triggers until the draft is published. */
    public Workflow update(String id, JsonNode definition) {
        Workflow workflow = get(id);
        if (definition instanceof ObjectNode object && definition.path("id").isMissingNode()) {
            object.put("id", id);
        }
        requireDraftShape(definition);
        SecretMasking.restoreMaskedSecret(definition, workflow.latestDefinition());
        if (!id.equals(definition.get("id").asString())) {
            throw new InvalidDefinitionException(new ValidationError("id_mismatch",
                    "Definition id '" + definition.get("id").asString() + "' does not match URL id '" + id + "'"));
        }
        workflow.editDraft(definition);
        return workflow;
    }

    /** Checks a definition against the catalog without saving it (the builder's Validate button). */
    public List<ValidationError> validate(JsonNode definition) {
        requireDraftShape(definition);
        return validator.validate(definition);
    }

    /**
     * Validates the draft against the catalog and promotes it to published. Publishing a
     * workflow with no pending draft is a no-op, so retries are safe.
     */
    public Workflow publish(String id) {
        Workflow workflow = get(id);
        JsonNode draft = workflow.draftDefinition().orElse(null);
        if (draft == null) {
            return workflow;
        }
        List<ValidationError> errors = validator.validate(draft);
        if (!errors.isEmpty()) {
            throw new InvalidDefinitionException(errors);
        }
        workflow.publishDraft();
        return workflow;
    }

    /**
     * Deletes the workflow and, through the database's cascades, its runs, steps and approvals.
     * Refused while a run is still going: cancel it first, so no worker is mid-step on deleted rows.
     */
    public void delete(String id) {
        Workflow workflow = get(id);
        if (workflows.hasActiveRuns(id)) {
            throw new ConflictException("workflow_has_active_runs",
                    "Workflow '" + id + "' has runs in progress; cancel them first");
        }
        workflows.delete(workflow);
    }

    private static void requireDraftShape(JsonNode definition) {
        if (definition == null || !definition.isObject()) {
            throw new InvalidDefinitionException(
                    new ValidationError("invalid_definition", "Definition must be a JSON object"));
        }
        JsonNode id = definition.path("id");
        if (!id.isString() || !ID_PATTERN.matcher(id.asString()).matches()) {
            throw new InvalidDefinitionException(new ValidationError("invalid_definition",
                    "Definition 'id' must be 1-100 characters of letters, digits, '_' or '-'"));
        }
        JsonNode name = definition.path("name");
        if (!name.isString() || name.asString().isBlank()) {
            throw new InvalidDefinitionException(
                    new ValidationError("invalid_definition", "Definition must have a non-empty 'name'"));
        }
    }
}
