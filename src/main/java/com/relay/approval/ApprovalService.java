package com.relay.approval;

import com.relay.common.ConflictException;
import com.relay.common.NotFoundException;
import com.relay.run.Run;
import com.relay.run.RunRepository;
import com.relay.run.RunStatus;
import com.relay.run.Step;
import com.relay.run.StepRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Human decisions on paused runs. Approving puts the run back in the queue; rejecting ends it
 * cancelled. The approval, its step and the run change in one transaction.
 */
@Service
@Transactional
public class ApprovalService {

    private final ApprovalRepository approvals;
    private final RunRepository runs;
    private final StepRepository steps;

    public ApprovalService(ApprovalRepository approvals, RunRepository runs, StepRepository steps) {
        this.approvals = approvals;
        this.runs = runs;
        this.steps = steps;
    }

    @Transactional(readOnly = true)
    public List<Approval> list(Approval.Status status) {
        return approvals.findByStatusOrderByCreatedAt(status);
    }

    @Transactional(readOnly = true)
    public Approval get(String id) {
        return approvals.findById(id).orElseThrow(() -> new NotFoundException("Approval '" + id + "' not found"));
    }

    public Approval decide(String id, boolean approve, String decider) {
        Approval approval = get(id);
        approval.decide(approve, decider); // 409 if already decided or closed

        Run run = runs.findById(approval.getRunId()).orElseThrow();
        if (run.getStatus() != RunStatus.WAITING_APPROVAL) {
            throw new ConflictException("run_not_waiting", "Run '" + run.getId() + "' is " + run.getStatus());
        }
        Step step = steps.findByRunIdAndSequence(run.getId(), approval.getStepSequence()).orElseThrow();
        ObjectNode output = JsonNodeFactory.instance.objectNode()
                .put("decision", approve ? "approved" : "rejected")
                .put("decided_by", decider)
                .put("decided_at", approval.getDecidedAt().toString());
        step.decided(output);

        if (approve) {
            run.resume();
        } else {
            run.cancel("approval_rejected",
                    "Rejected by " + decider + " at approval node '" + approval.getNodeId() + "'");
        }
        return approval;
    }
}
