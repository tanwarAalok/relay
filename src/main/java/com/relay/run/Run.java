package com.relay.run;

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
    }

    /** A new run, queued for a worker to pick up. */
    public static Run queued(String workflowId, RunTrigger trigger, JsonNode input, JsonNode definitionSnapshot) {
        return new Run(workflowId, trigger, input, definitionSnapshot);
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
