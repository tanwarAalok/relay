package com.relay.approval;

import com.relay.common.ConflictException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;

/** A decision a paused run is waiting for. Approved rows are what unlock sensitive nodes. */
@Entity
@Table(name = "approvals")
public class Approval {

    public enum Status { PENDING, APPROVED, REJECTED, CLOSED }

    @Id
    private String id;

    @Column(nullable = false, updatable = false)
    private String runId;

    @Column(nullable = false, updatable = false)
    private String nodeId;

    /** The approval step's sequence: the gate only accepts approvals from earlier in the run. */
    @Column(nullable = false, updatable = false)
    private int stepSequence;

    /** Shown to the approver; already resolved from the node's message template. */
    @Column(nullable = false, updatable = false)
    private String message;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    private String decidedBy;
    private Instant decidedAt;

    @Version
    private long version;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    protected Approval() {
        // for JPA
    }

    private Approval(String runId, String nodeId, int stepSequence, String message) {
        this.id = "apr_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        this.runId = runId;
        this.nodeId = nodeId;
        this.stepSequence = stepSequence;
        this.message = message;
        this.status = Status.PENDING;
    }

    public static Approval pending(String runId, String nodeId, int stepSequence, String message) {
        return new Approval(runId, nodeId, stepSequence, message);
    }

    /** Records the decision; a decision is final, so deciding twice is a conflict. */
    void decide(boolean approve, String decider) {
        if (status != Status.PENDING) {
            throw new ConflictException("approval_already_decided",
                    "Approval '" + id + "' is already " + status.name().toLowerCase());
        }
        status = approve ? Status.APPROVED : Status.REJECTED;
        decidedBy = decider;
        decidedAt = Instant.now();
    }

    /** The run was cancelled: the approval is no longer actionable. */
    public void close() {
        if (status == Status.PENDING) {
            status = Status.CLOSED;
            decidedAt = Instant.now();
        }
    }

    public String getId() {
        return id;
    }

    public String getRunId() {
        return runId;
    }

    public String getNodeId() {
        return nodeId;
    }

    public int getStepSequence() {
        return stepSequence;
    }

    public String getMessage() {
        return message;
    }

    public Status getStatus() {
        return status;
    }

    public String getDecidedBy() {
        return decidedBy;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
