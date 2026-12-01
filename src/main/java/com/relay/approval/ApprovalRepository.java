package com.relay.approval;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ApprovalRepository extends JpaRepository<Approval, String> {

    List<Approval> findByStatusOrderByCreatedAt(Approval.Status status);

    Optional<Approval> findByRunIdAndStatus(String runId, Approval.Status status);

    /** The gate: was a sensitive node preceded by an approved decision in the same run? */
    boolean existsByRunIdAndStatusAndStepSequenceLessThan(String runId, Approval.Status status, int stepSequence);
}
