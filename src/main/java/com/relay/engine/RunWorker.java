package com.relay.engine;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Polls Postgres for runnable runs and executes them. Postgres is the queue: a queued run is the
 * job, so there's nothing to keep in sync. Many workers can poll at once: {@code SKIP LOCKED}
 * hands each of them different rows without blocking.
 */
@Component
public class RunWorker implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(RunWorker.class);

    /**
     * Claims runs that are due and not held by a live worker, in one atomic statement. Bumping
     * {@code version} makes any previous holder's next save fail its optimistic-lock check.
     */
    private static final String CLAIM = """
            update runs
               set status = 'RUNNING',
                   lease_owner = :worker,
                   lease_until = now() + make_interval(secs => :leaseSeconds),
                   started_at = coalesce(started_at, now()),
                   version = version + 1
             where id in (select id from runs
                           where status in ('QUEUED', 'RUNNING')
                             and next_run_at <= now()
                             and (lease_until is null or lease_until < now())
                           order by next_run_at
                           limit :batch
                           for update skip locked)
            returning id
            """;

    private final JdbcClient jdbc;
    private final RunEngine engine;
    private final WorkerProperties props;
    private final String workerId = "worker-" + UUID.randomUUID().toString().substring(0, 8);
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    public RunWorker(JdbcClient jdbc, RunEngine engine, WorkerProperties props) {
        this.jdbc = jdbc;
        this.engine = engine;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${relay.worker.poll-interval}")
    void poll() {
        if (props.enabled()) {
            // keep going while there's work; wait for the next poll once the queue is empty
            while (processBatch() > 0) {
                log.debug("Batch done, polling again");
            }
        }
    }

    /** Claims one batch, runs each claimed run on its own virtual thread, and waits for all. */
    // ponytail: a batch waits for its slowest run; hand runs to a bounded pool if that starts to matter
    public int processBatch() {
        List<String> claimed = claim(props.batchSize());
        if (claimed.isEmpty()) {
            return 0;
        }
        List<Callable<Void>> tasks = claimed.stream().<Callable<Void>>map(id -> () -> {
            try {
                engine.execute(id);
            } catch (RuntimeException e) {
                log.error("Run {} hit an unexpected error; it will be retried after its lease expires", id, e);
            }
            return null;
        }).toList();
        try {
            threads.invokeAll(tasks);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return claimed.size();
    }

    /** Runs batches until nothing is due. For tests and demos. */
    public void drain() {
        for (int i = 0; i < 1000 && processBatch() > 0; i++) {
            // keep going
        }
    }

    List<String> claim(int batch) {
        return jdbc.sql(CLAIM)
                .param("worker", workerId)
                .param("leaseSeconds", props.lease().toSeconds())
                .param("batch", batch)
                .query(String.class)
                .list();
    }

    @Override
    public void close() {
        threads.close();
    }
}
