package com.relay.engine;

import com.relay.ai.TokenUsage;
import com.relay.approval.Approval;
import com.relay.approval.ApprovalRepository;
import com.relay.catalog.NodeCatalog;
import com.relay.catalog.NodeType;
import com.relay.run.Run;
import com.relay.run.RunRepository;
import com.relay.run.RunStatus;
import com.relay.run.Step;
import com.relay.run.StepRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Executes a claimed run node by node until it finishes, fails, or parks (delay).
 * <p>
 * Persist, then advance: each node's step row and the run's move to the next node commit in one
 * transaction, so after a crash the database says exactly which steps are done. No transaction is
 * open while a node calls out. If another worker took the run over (lease expired), the
 * {@code @Version} check rejects our next save and we stop.
 */
@Component
public class RunEngine {

    static final int MAX_ATTEMPTS = 3;

    private static final Logger log = LoggerFactory.getLogger(RunEngine.class);

    private final RunRepository runs;
    private final StepRepository steps;
    private final ApprovalRepository approvals;
    private final NodeExecutor executor;
    private final NodeCatalog catalog;
    private final TransactionTemplate tx;
    private final WorkerProperties props;

    public RunEngine(RunRepository runs, StepRepository steps, ApprovalRepository approvals, NodeExecutor executor,
                     NodeCatalog catalog, TransactionTemplate tx, WorkerProperties props) {
        this.catalog = catalog;
        this.runs = runs;
        this.steps = steps;
        this.approvals = approvals;
        this.executor = executor;
        this.tx = tx;
        this.props = props;
    }

    public void execute(String runId) {
        try {
            Run run = runs.findById(runId).orElseThrow();
            while (run.getStatus() == RunStatus.RUNNING && !run.getNextRunAt().isAfter(Instant.now())) {
                run = executeCurrentNode(run);
            }
        } catch (ObjectOptimisticLockingFailureException e) {
            log.warn("Run {} was taken over by another worker; stopping here", runId);
        }
    }

    private Run executeCurrentNode(Run run) {
        if (runs.isCancelRequested(run.getId())) {
            // cooperative cancel: the previous step finished, no further node runs
            run.cancel("cancelled", "Cancelled on request");
            return runs.save(run);
        }
        if (run.getCurrentNodeId() == null) {
            run.succeed();
            return runs.save(run);
        }
        if (run.stepCapReached()) {
            run.fail("step_cap_exceeded", "Run exceeded limits.max_steps (" + run.maxSteps() + ")");
            return runs.save(run);
        }
        JsonNode node = run.node(run.getCurrentNodeId());
        if (node == null) {
            run.fail("unknown_node", "Node '" + run.getCurrentNodeId() + "' is not in the definition");
            return runs.save(run);
        }

        int sequence = run.getStepsExecuted() + 1;
        // a resumed run finds the row its previous worker wrote, and so reuses the same idempotency key
        Step step = steps.findByRunIdAndSequence(run.getId(), sequence)
                .orElseGet(() -> steps.save(Step.start(run.getId(), sequence, node.path("id").asString(),
                        node.path("type").asString())));

        JsonNode input = null;
        Result result;
        if (!passesApprovalGate(run, node, sequence)) {
            result = new Result(null, NodeFailure.permanent("approval_required", "Node '" + step.getNodeId()
                    + "' (" + step.getNodeType() + ") needs an approved approval earlier in this run"), 0);
            return complete(run, step, null, result);
        }
        if ("ai".equals(step.getNodeType()) && run.aiTokenBudgetSpent()) {
            result = new Result(null, NodeFailure.permanent("ai_token_budget_exceeded",
                    "Run used " + run.getAiTokensUsed() + " AI tokens; limits.max_ai_tokens is " + run.maxAiTokens()), 0);
            return complete(run, step, null, result);
        }
        try {
            input = TemplateResolver.resolve(node.path("params"), context(run));
            result = executeWithRetries(node, input, step.getIdempotencyKey());
        } catch (TemplateResolver.TemplateException e) {
            result = new Result(null, NodeFailure.permanent("template_unresolved", e.getMessage()), 0);
        }
        return complete(run, step, input, result);
    }

    /**
     * Sensitive nodes (catalog: requires_approval) run only if this run has an APPROVED approval
     * from an earlier step. The check reads the database, never node output: nothing a model
     * writes can satisfy it.
     */
    private boolean passesApprovalGate(Run run, JsonNode node, int sequence) {
        boolean sensitive = catalog.nodeType(node.path("type").asString())
                .map(NodeType::requiresApproval)
                .orElse(true); // unknown type: treat as sensitive
        return !sensitive || approvals.existsByRunIdAndStatusAndStepSequenceLessThan(
                run.getId(), Approval.Status.APPROVED, sequence);
    }

    private Run complete(Run run, Step step, JsonNode input, Result result) {
        return tx.execute(status -> {
            if (result.usage().total() > 0) {
                step.recordTokens(result.usage().input(), result.usage().output());
                run.addAiTokens(result.usage().total());
            }
            if (result.failure() != null) {
                NodeFailure f = result.failure();
                step.fail(input, f.code(), f.getMessage(), result.attempts());
                run.fail(f.code(), "Node '" + step.getNodeId() + "' failed: " + f.getMessage());
            } else {
                NodeOutcome outcome = result.outcome();
                step.succeed(input, outcome.output(), result.attempts()); // an approval step then waits instead
                run.advance(outcome.nextNodeId(), props.lease());
                if (outcome instanceof NodeOutcome.AwaitApproval await) {
                    Approval approval = approvals.save(Approval.pending(
                            run.getId(), step.getNodeId(), step.getSequence(), await.message()));
                    step.await(input, approval.getId());
                    run.awaitApproval();
                } else if (outcome instanceof NodeOutcome.Wait wait) {
                    run.parkUntil(Instant.now().plus(wait.delay()));
                } else if (outcome.nextNodeId() == null) {
                    run.succeed();
                }
            }
            steps.save(step);
            return runs.save(run);
        });
    }

    private record Result(NodeOutcome outcome, NodeFailure failure, int attempts, TokenUsage usage) {

        Result(NodeOutcome outcome, NodeFailure failure, int attempts) {
            this(outcome, failure, attempts, new TokenUsage());
        }
    }

    /** Up to MAX_ATTEMPTS tries with exponential backoff and jitter; every try sends the same idempotency key. */
    private Result executeWithRetries(JsonNode node, JsonNode input, String idempotencyKey) {
        TokenUsage usage = new TokenUsage(); // summed over every attempt
        for (int attempt = 1; ; attempt++) {
            try {
                return new Result(executor.execute(node, input, idempotencyKey, usage), null, attempt, usage);
            } catch (NodeFailure f) {
                if (!f.retryable() || attempt == MAX_ATTEMPTS) {
                    return new Result(null, f, attempt, usage);
                }
                sleep(backoff(attempt));
            }
        }
    }

    private Duration backoff(int attempt) {
        long base = props.retryBackoff().toMillis() << (attempt - 1); // 1s, 2s, ...
        double jitter = 0.8 + ThreadLocalRandom.current().nextDouble(0.4); // ±20%: retries from many runs don't align
        return Duration.ofMillis(Math.round(base * jitter));
    }

    private static void sleep(Duration d) {
        try {
            Thread.sleep(d); // a virtual thread: waiting is cheap
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while backing off", e);
        }
    }

    /** What templates can see: the trigger body and the latest output of every node run so far. */
    private JsonNode context(Run run) {
        ObjectNode context = JsonNodeFactory.instance.objectNode();
        context.putObject("trigger").set("body", run.getInput());
        ObjectNode nodes = context.putObject("nodes");
        for (Step s : steps.findByRunIdOrderBySequence(run.getId())) {
            if (s.getStatus() == Step.Status.SUCCEEDED) {
                nodes.putObject(s.getNodeId()).set("output", s.getOutput());
            }
        }
        return context;
    }
}
