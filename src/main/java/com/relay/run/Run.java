package com.relay.run;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;

/**
 * One execution of a workflow. Refers to its workflow by id only: the run carries its own
 * definition snapshot, so it never needs the live workflow.
 */
@Entity
@Table(name = "runs")
public class Run {

    /** Used when a definition sets no limits.max_steps. */
    static final int DEFAULT_MAX_STEPS = 100;

    @Id
    private String id;

    @Column(nullable = false, updatable = false)
    private String workflowId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RunStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_type", nullable = false, updatable = false)
    private RunTrigger trigger;

    /** The trigger body; templates read it as {{trigger.body.*}}. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false)
    private JsonNode input;

    /** The published definition as it was when the run was triggered. Never changes. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false)
    private JsonNode definitionSnapshot;

    /** The node to execute next; null once the run has finished. */
    private String currentNodeId;

    /** Every node execution counts, loop repeats included; checked against limits.max_steps. */
    @Column(nullable = false)
    private int stepsExecuted;

    /** Earliest time a worker may pick the run up: now when queued, later while a delay runs. */
    @Column(nullable = false)
    private Instant nextRunAt;

    /** The worker holding the run, and until when. An expired lease means the worker died. */
    private String leaseOwner;
    private Instant leaseUntil;

    /**
     * Set by a cancel request while a worker runs this run (see RunService.cancel). Never written
     * through the entity, so a worker saving the run can't overwrite a request it hasn't seen.
     */
    @Column(insertable = false, updatable = false)
    private boolean cancelRequested;

    private String errorCode;
    private String errorMessage;
    private Instant startedAt;
    private Instant finishedAt;

    /** Sum over the run's AI steps, for cost visibility (and a future max_ai_tokens cap). */
    @Column(nullable = false)
    private long aiTokensUsed;

    @Version
    private long version;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private Instant updatedAt;

    protected Run() {
        // for JPA
    }

    private Run(String workflowId, RunTrigger trigger, JsonNode input, JsonNode definitionSnapshot) {
        this.id = "run_" + UUID.randomUUID().toString().replace("-", "");
        this.workflowId = workflowId;
        this.status = RunStatus.QUEUED;
        this.trigger = trigger;
        this.input = input;
        this.definitionSnapshot = definitionSnapshot;
        this.currentNodeId = definitionSnapshot.path("entry").asString(null);
        this.nextRunAt = Instant.now();
    }

    /** A new run, queued for a worker to pick up. */
    public static Run queued(String workflowId, RunTrigger trigger, JsonNode input, JsonNode definitionSnapshot) {
        return new Run(workflowId, trigger, input, definitionSnapshot);
    }

    /** limits.max_steps from the snapshot; the validator guarantees it is a positive integer when present. */
    public int maxSteps() {
        return definitionSnapshot.path("limits").path("max_steps").asInt(DEFAULT_MAX_STEPS);
    }

    /** limits.max_ai_tokens; absent = no cap. */
    public long maxAiTokens() {
        return definitionSnapshot.path("limits").path("max_ai_tokens").asLong(Long.MAX_VALUE);
    }

    public boolean aiTokenBudgetSpent() {
        return aiTokensUsed >= maxAiTokens();
    }

    public boolean stepCapReached() {
        return stepsExecuted >= maxSteps();
    }

    /** The current node finished: move on (null next = no more nodes) and keep the lease. */
    public void advance(String nextNodeId, Duration lease) {
        stepsExecuted++;
        currentNodeId = nextNodeId;
        leaseUntil = Instant.now().plus(lease);
    }

    /** Leave the run for a later claim (durable timer): no thread waits for it. */
    public void parkUntil(Instant when) {
        nextRunAt = when;
        releaseLease();
    }

    /** An approval node ran: park until a human decides. The current node has already advanced. */
    public void awaitApproval() {
        status = RunStatus.WAITING_APPROVAL;
        releaseLease();
    }

    /** Approved: back in the queue, claimable right away. */
    public void resume() {
        status = RunStatus.RUNNING;
        nextRunAt = Instant.now();
    }

    public void cancel(String code, String reason) {
        errorCode = code;
        errorMessage = reason;
        finish(RunStatus.CANCELLED);
    }

    /** A node of the snapshot by id, or null. */
    public JsonNode node(String nodeId) {
        for (JsonNode node : definitionSnapshot.path("nodes")) {
            if (nodeId.equals(node.path("id").asString(null))) {
                return node;
            }
        }
        return null;
    }

    public void addAiTokens(long tokens) {
        aiTokensUsed += tokens;
    }

    public void succeed() {
        finish(RunStatus.SUCCEEDED);
    }

    public void fail(String code, String message) {
        errorCode = code;
        errorMessage = message;
        finish(RunStatus.FAILED);
    }

    private void finish(RunStatus terminal) {
        status = terminal;
        finishedAt = Instant.now();
        releaseLease();
    }

    private void releaseLease() {
        leaseOwner = null;
        leaseUntil = null;
    }

    public String getId() {
        return id;
    }

    public String getWorkflowId() {
        return workflowId;
    }

    public RunStatus getStatus() {
        return status;
    }

    public RunTrigger getTrigger() {
        return trigger;
    }

    public JsonNode getInput() {
        return input;
    }

    public JsonNode getDefinitionSnapshot() {
        return definitionSnapshot;
    }

    public String getCurrentNodeId() {
        return currentNodeId;
    }

    public int getStepsExecuted() {
        return stepsExecuted;
    }

    public Instant getNextRunAt() {
        return nextRunAt;
    }

    public boolean isCancelRequested() {
        return cancelRequested;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public long getAiTokensUsed() {
        return aiTokensUsed;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
