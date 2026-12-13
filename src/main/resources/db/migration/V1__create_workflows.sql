-- A workflow is a named, versioned graph of typed nodes.
-- The full definition (trigger, entry, limits, nodes) is stored as JSONB in the
-- exact shape of data/seed_workflows.json: that shape is the public contract.
create table workflows (
    id          text        primary key,
    name        text        not null,
    description text,
    status      text        not null check (status in ('DRAFT', 'PUBLISHED')),
    definition  jsonb       not null,
    -- optimistic-locking counter (JPA @Version): concurrent edits fail instead of overwriting
    version     bigint      not null default 0,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now()
);
