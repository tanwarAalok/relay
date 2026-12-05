package com.relay.run;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;

/**
 * One execution of one node in a run. The row is written before the node runs, so a worker
 * that resumes after a crash finds it and reuses its idempotency key.
 */
@Entity
@Table(name = "steps")
public class Step {

    public enum Status { RUNNING, WAITING, SUCCEEDED, FAILED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private String runId;

    /** 1, 2, 3… in execution order; a node visited twice in a loop gets two sequences. */
    @Column(nullable = false, updatable = false)
    private int sequence;

    @Column(nullable = false, updatable = false)
    private String nodeId;

    @Column(nullable = false, updatable = false)
    private String nodeType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(nullable = false)
    private int attempts;

    /** Params after template resolution: exactly what the node was called with. */
    @JdbcTypeCode(SqlTypes.JSON)
    private JsonNode input;

    @JdbcTypeCode(SqlTypes.JSON)
    private JsonNode output;

    private String errorCode;
    private String errorMessage;

    @Column(updatable = false)
    private String idempotencyKey;

    /** For an AI step: tokens billed, summed over the first try and any repair. */
    private Integer inputTokens;
    private Integer outputTokens;

    /** For an approval step: the decision it waits for. */
    private String approvalId;

    @Column(nullable = false, updatable = false)
    private Instant startedAt;

    private Instant finishedAt;

    protected Step() {
        // for JPA
    }

    private Step(String runId, int sequence, String nodeId, String nodeType) {
        this.runId = runId;
        this.sequence = sequence;
        this.nodeId = nodeId;
        this.nodeType = nodeType;
        this.status = Status.RUNNING;
        this.idempotencyKey = runId + ":" + nodeId + ":" + sequence;
        this.startedAt = Instant.now();
    }

    public static Step start(String runId, int sequence, String nodeId, String nodeType) {
        return new Step(runId, sequence, nodeId, nodeType);
    }

    public void succeed(JsonNode input, JsonNode output, int attempts) {
        finish(Status.SUCCEEDED, input, attempts);
        this.output = output;
    }

    public void fail(JsonNode input, String code, String message, int attempts) {
        finish(Status.FAILED, input, attempts);
        this.errorCode = code;
        this.errorMessage = message;
    }

    public void recordTokens(long input, long output) {
        this.inputTokens = Math.toIntExact(input);
        this.outputTokens = Math.toIntExact(output);
    }

    /** An approval node ran: the step waits for the decision (it finishes when the approval is decided). */
    public void await(JsonNode input, String approvalId) {
        this.status = Status.WAITING;
        this.input = input;
        this.attempts = 1;
        this.approvalId = approvalId;
    }

    /** The approval this step was waiting for has been decided. */
    public void decided(JsonNode output) {
        this.status = Status.SUCCEEDED;
        this.output = output;
        this.finishedAt = Instant.now();
    }

    private void finish(Status status, JsonNode input, int attempts) {
        this.status = status;
        this.input = input;
        this.attempts = attempts;
        this.finishedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public String getRunId() {
        return runId;
    }

    public int getSequence() {
        return sequence;
    }

    public String getNodeId() {
        return nodeId;
    }

    public String getNodeType() {
        return nodeType;
    }

    public Status getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public JsonNode getInput() {
        return input;
    }

    public JsonNode getOutput() {
        return output;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    /** {@code {run_id}:{node_id}:{sequence}}: same on every retry and resume, new on each loop pass. */
    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public Integer getInputTokens() {
        return inputTokens;
    }

    public Integer getOutputTokens() {
        return outputTokens;
    }

    public String getApprovalId() {
        return approvalId;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }
}
