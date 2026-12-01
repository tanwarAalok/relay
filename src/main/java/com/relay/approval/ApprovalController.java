package com.relay.approval;

import com.relay.common.BadRequestException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/approvals")
class ApprovalController {

    /** One shared demo token means no user identity; the decider can still be named in the body. */
    static final String DEFAULT_DECIDER = "demo-approver";

    private final ApprovalService service;

    ApprovalController(ApprovalService service) {
        this.service = service;
    }

    @GetMapping
    List<ApprovalView> list(@RequestParam(defaultValue = "pending") String status) {
        return service.list(parse(status)).stream().map(ApprovalView::from).toList();
    }

    @GetMapping("/{id}")
    ApprovalView get(@PathVariable String id) {
        return ApprovalView.from(service.get(id));
    }

    @PostMapping("/{id}/approve")
    ApprovalView approve(@PathVariable String id, @RequestBody(required = false) Decision decision) {
        return ApprovalView.from(service.decide(id, true, decider(decision)));
    }

    @PostMapping("/{id}/reject")
    ApprovalView reject(@PathVariable String id, @RequestBody(required = false) Decision decision) {
        return ApprovalView.from(service.decide(id, false, decider(decision)));
    }

    private static String decider(Decision decision) {
        return decision == null || decision.decidedBy() == null || decision.decidedBy().isBlank()
                ? DEFAULT_DECIDER : decision.decidedBy();
    }

    private static Approval.Status parse(String status) {
        try {
            return Approval.Status.valueOf(status.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("invalid_status", "Unknown approval status '" + status + "'");
        }
    }

    record Decision(String decidedBy) {
    }

    record ApprovalView(String id, String runId, String nodeId, String message, String status,
                        String decidedBy, Instant decidedAt, Instant createdAt) {

        static ApprovalView from(Approval a) {
            return new ApprovalView(a.getId(), a.getRunId(), a.getNodeId(), a.getMessage(),
                    a.getStatus().name().toLowerCase(Locale.ROOT), a.getDecidedBy(), a.getDecidedAt(),
                    a.getCreatedAt());
        }
    }
}
