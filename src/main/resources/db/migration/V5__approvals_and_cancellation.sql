-- A human decision a run is waiting for (approval node). Decisions are recorded, never deleted.
create table approvals (
    id            text        primary key,
    run_id        text        not null references runs (id),
    node_id       text        not null,
    step_sequence int         not null,
    message       text        not null,
    status        text        not null check (status in ('PENDING', 'APPROVED', 'REJECTED', 'CLOSED')),
    decided_by    text,
    decided_at    timestamptz,
    version       bigint      not null default 0,
    created_at    timestamptz not null default now()
);
create index approvals_pending_idx on approvals (created_at) where status = 'PENDING';
create index approvals_run_id_idx on approvals (run_id);
-- a run waits for at most one decision at a time
create unique index approvals_one_pending_per_run on approvals (run_id) where status = 'PENDING';

-- an approval step stays 'WAITING' until it is decided
alter table steps drop constraint steps_status_check;
alter table steps add constraint steps_status_check check (status in ('RUNNING', 'WAITING', 'SUCCEEDED', 'FAILED'));
alter table steps add column approval_id text references approvals (id);

-- set by POST /runs/{id}/cancel while a worker is executing the run; checked between steps
alter table runs add column cancel_requested boolean not null default false;
