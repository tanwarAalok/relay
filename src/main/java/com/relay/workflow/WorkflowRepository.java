package com.relay.workflow;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface WorkflowRepository extends JpaRepository<Workflow, String> {

    /** SQL, not a Run query: the workflow package must not depend on run (run depends on it). */
    @Query(value = """
            select exists(select 1 from runs where workflow_id = :id
                          and status in ('QUEUED', 'RUNNING', 'WAITING_APPROVAL'))
            """, nativeQuery = true)
    boolean hasActiveRuns(String id);
}
