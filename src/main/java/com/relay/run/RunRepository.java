package com.relay.run;

import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface RunRepository extends JpaRepository<Run, String> {

    List<Run> findTop50ByOrderByCreatedAtDesc();

    /** Newest first; a null filter matches everything. */
    @Query("""
            select r from Run r
             where (:workflowId is null or r.workflowId = :workflowId)
               and (:status is null or r.status = :status)
             order by r.createdAt desc""")
    List<Run> search(String workflowId, RunStatus status, Limit limit);

    /** Read on its own so the engine sees a cancel request without reloading (and un-fencing) the run. */
    @Query("select r.cancelRequested from Run r where r.id = :id")
    boolean isCancelRequested(String id);

    /**
     * Cancels a run no live worker holds (queued, waiting for approval, parked, or its worker
     * died). Conditional, so it can't race a claim; bumps the version to fence off a slow worker.
     * Returns 1 if the run was cancelled.
     */
    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            update runs
               set status = 'CANCELLED', error_code = 'cancelled', error_message = 'Cancelled on request',
                   finished_at = now(), lease_owner = null, lease_until = null, version = version + 1
             where id = :id
               and (status in ('QUEUED', 'WAITING_APPROVAL')
                    or (status = 'RUNNING' and (lease_until is null or lease_until < now())))""")
    int cancelIfIdle(String id);

    /** A worker is executing the run: ask it to stop before its next node. No version bump. */
    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value = "update runs set cancel_requested = true where id = :id and status = 'RUNNING'")
    int requestCancel(String id);

    /**
     * A cancelled run's pending approval is no longer actionable. Lives here, not in the approval
     * package, to keep the run package free of a dependency on it. Bumps the version so an approve
     * racing this cancel fails instead of overwriting it.
     */
    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            update approvals set status = 'CLOSED', decided_at = now(), version = version + 1
             where run_id = :runId and status = 'PENDING'""")
    int closePendingApprovals(String runId);
}
