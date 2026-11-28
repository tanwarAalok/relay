-- A run is one execution of a workflow. It carries its own copy of the published
-- definition taken at trigger time (definition_snapshot), so editing or republishing
-- the workflow never changes what an in-flight or historical run executes.
-- Execution columns (current node, step count, lease) arrive with the worker.
create table runs (
    id                  text        primary key,
    workflow_id         text        not null references workflows (id),
    status              text        not null check (status in
                            ('QUEUED', 'RUNNING', 'WAITING_APPROVAL', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    trigger_type        text        not null check (trigger_type in ('MANUAL', 'WEBHOOK')),
    input               jsonb       not null,
    definition_snapshot jsonb       not null,
    version             bigint      not null default 0,
    created_at          timestamptz not null default now(),
    updated_at          timestamptz not null default now()
);

-- run history per workflow, newest first (console, API listing)
create index runs_workflow_id_created_at_idx on runs (workflow_id, created_at desc);
