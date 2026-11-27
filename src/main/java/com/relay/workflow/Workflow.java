package com.relay.workflow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Optional;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;

/**
 * A workflow with a frozen published definition (what triggers run) and an optional
 * draft being edited alongside it. Definitions keep the public seed JSON shape.
 */
@Entity
@Table(name = "workflows")
public class Workflow {

    @Id
    private String id;

    @Column(nullable = false)
    private String name;

    private String description;

    @JdbcTypeCode(SqlTypes.JSON)
    private JsonNode publishedDefinition;

    @JdbcTypeCode(SqlTypes.JSON)
    private JsonNode draftDefinition;

    @Version
    private long version;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private Instant updatedAt;

    protected Workflow() {
        // for JPA
    }

    private Workflow(JsonNode definition) {
        this.id = definition.required("id").asString();
        describeFrom(definition);
    }

    /** A brand-new workflow that exists only as a draft. */
    public static Workflow newDraft(JsonNode definition) {
        Workflow workflow = new Workflow(definition);
        workflow.draftDefinition = definition;
        return workflow;
    }

    /** A workflow that is published as-is (used for seeds, which are validated first). */
    public static Workflow newPublished(JsonNode definition) {
        Workflow workflow = new Workflow(definition);
        workflow.publishedDefinition = definition;
        return workflow;
    }

    /** Replaces the draft; the published definition, if any, keeps serving triggers. */
    public void editDraft(JsonNode definition) {
        this.draftDefinition = definition;
        describeFrom(definition);
    }

    /** Promotes the draft to published. The caller must have validated the draft. */
    public void publishDraft() {
        if (draftDefinition == null) {
            throw new IllegalStateException("Workflow " + id + " has no draft to publish");
        }
        this.publishedDefinition = draftDefinition;
        this.draftDefinition = null;
    }

    private void describeFrom(JsonNode definition) {
        this.name = definition.required("name").asString();
        this.description = definition.path("description").asString(null);
    }

    public WorkflowStatus status() {
        return publishedDefinition != null ? WorkflowStatus.PUBLISHED : WorkflowStatus.DRAFT;
    }

    public boolean hasDraft() {
        return draftDefinition != null;
    }

    /** The definition an editor works on: the draft if there is one, otherwise the published one. */
    public JsonNode latestDefinition() {
        return draftDefinition != null ? draftDefinition : publishedDefinition;
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public Optional<JsonNode> publishedDefinition() {
        return Optional.ofNullable(publishedDefinition);
    }

    public Optional<JsonNode> draftDefinition() {
        return Optional.ofNullable(draftDefinition);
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
