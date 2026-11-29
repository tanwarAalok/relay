-- Execution state on runs: where the run is, who holds it, and when it may run next.
alter table runs
    add column current_node_id text,
    add column steps_executed  int         not null default 0,
    add column next_run_at     timestamptz not null default now(),
    add column lease_owner     text,
    add column lease_until     timestamptz,
    add column error_code      text,
    add column error_message   text,
    add column started_at      timestamptz,
    add column finished_at     timestamptz;

-- runs created before this migration start at their workflow's entry node
update runs set current_node_id = definition_snapshot ->> 'entry' where current_node_id is null;

-- the claim query only looks at runnable runs: keep that index small
create index runs_claimable_idx on runs (next_run_at) where status in ('QUEUED', 'RUNNING');

-- One row per node execution, in order: the run's trace.
create table steps (
    id              bigint generated always as identity primary key,
    run_id          text        not null references runs (id),
    sequence        int         not null,
    node_id         text        not null,
    node_type       text        not null,
    status          text        not null check (status in ('RUNNING', 'SUCCEEDED', 'FAILED')),
    attempts        int         not null default 0,
    input           jsonb,
    output          jsonb,
    error_code      text,
    error_message   text,
    idempotency_key text,
    started_at      timestamptz not null default now(),
    finished_at     timestamptz,
    unique (run_id, sequence)  -- a resumed step reuses its row (and its idempotency key)
);
