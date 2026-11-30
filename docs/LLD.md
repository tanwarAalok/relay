# Relay: Low-Level Design

> **Status.** Sections marked ✅ describe code that exists. Sections marked **(planned)** are the
> concrete design for the next phases and will be revised as they are built.
> Architecture overview: [HLD.md](HLD.md).

## 1. Code structure

Package-by-feature under `com.relay`. Each feature owns its entity, repository, service,
controller and DTOs; cross-cutting pieces live in `api` and `common`.

```
com.relay
├── RelayApplication
├── api/          HTTP concerns shared by all features
│   ├── ApiTokenFilter          bearer-token check (servlet filter)
│   ├── ApiExceptionHandler     domain exceptions → contract error body
│   └── ErrorResponse           {"error": {message, code, details}}
├── common/       domain exceptions, no HTTP knowledge
│   ├── NotFoundException       → 404
│   ├── BadRequestException     → 400
│   ├── UnauthorizedException   → 401
│   └── ConflictException       → 409
├── catalog/      node and trigger types (static config)
│   ├── NodeCatalog, NodeType, TriggerType, ParamSpec   records
│   └── CatalogConfig            loads data/node_catalog.json once
├── workflow/     definitions and their lifecycle
│   ├── Workflow (entity), WorkflowRepository, WorkflowStatus
│   ├── WorkflowService          create / edit draft / publish
│   ├── DefinitionValidator, ValidationError, InvalidDefinitionException
│   ├── SecretMasking            write-only webhook secrets
│   ├── WorkflowController, WorkflowResponse, WorkflowSummary
│   └── WorkflowSeeder           loads data/seed_workflows.json at startup
├── run/          runs and triggers
│   ├── Run, Step (entities), RunRepository, StepRepository, RunStatus, RunTrigger
│   ├── RunService               manual + webhook triggers, snapshots, run + trace view
│   └── RunController, HookController, RunResponse
├── engine/       worker and execution
│   ├── RunWorker                poller; SKIP LOCKED claim + lease; virtual thread per run
│   ├── RunEngine                step loop, step cap, retries, persist-then-advance
│   ├── NodeExecutor             one method per node type, dispatched by a switch
│   ├── NodeOutcome, NodeFailure what a node returns / how it fails (retryable or not)
│   ├── TemplateResolver         {{trigger.body.x}}, {{nodes.id.output.y}}
│   └── WorkerProperties         relay.worker.* settings
├── approval/     (planned) Approval entity, service, API
└── ai/           (planned) ModelProvider interface, real + fake providers
```

**Dependency rule:** `run → workflow → catalog`; `engine → run, workflow, catalog`. Nothing
depends on `engine`. Services throw `common` exceptions; only `api` maps them to HTTP.

## 2. Domain model

### 2.1 Workflow ✅
| Field | Type | Notes |
|---|---|---|
| `id` | `String` | URL-safe: `[A-Za-z0-9_-]{1,100}` |
| `name`, `description` | `String` | Taken from the most recently saved definition |
| `publishedDefinition` | `JsonNode?` | What triggers run. Null until first publish |
| `draftDefinition` | `JsonNode?` | Pending edits. Null when nothing is pending |
| `version` | `long` | `@Version` optimistic lock |

Behaviour: `newDraft(def)`, `newPublished(def)` (seeds), `editDraft(def)`, `publishDraft()`.
`status()` is **derived**: `PUBLISHED` if a published definition exists, else `DRAFT`.

### 2.2 Run ✅
| Field | Type | Notes |
|---|---|---|
| `id` | `String` | `run_` + 32 hex chars (random UUID) |
| `workflowId` | `String` | Plain id, not a JPA relation: a run never needs the live workflow |
| `status` | `RunStatus` | `QUEUED … CANCELLED` |
| `trigger` | `RunTrigger` | `MANUAL`, `WEBHOOK` |
| `input` | `JsonNode` | Trigger body, read by templates as `trigger.body` |
| `definitionSnapshot` | `JsonNode` | Published definition at trigger time, secret removed; immutable |
| `currentNodeId` | `String?` | Next node to execute; null once the last node is done |
| `stepsExecuted` | `int` | Every node execution counts, including loop repeats |
| `nextRunAt` | `Instant` | Earliest time a worker may claim it (delays) |
| `leaseOwner`, `leaseUntil` | | Which worker holds it, until when |
| `errorCode`, `errorMessage` | | Why it failed |
| `startedAt`, `finishedAt` | `Instant?` | First claim; terminal status |
| `aiTokensUsed` *(planned)* | `long` | Sum over AI steps |

Behaviour: `advance(next, lease)`, `parkUntil(t)`, `succeed()`, `fail(code, message)`,
`stepCapReached()` (`limits.max_steps`, default 100).

### 2.3 Step ✅
One row per node execution; together they form the run's trace. Written as `RUNNING` before
the node runs, so a resumed run finds it and reuses its idempotency key.
`runId`, `sequence` (1, 2, 3… in execution order), `nodeId`, `nodeType`, `status`
(`RUNNING`, `SUCCEEDED`, `FAILED`), `attempts`, `input` (params after templates), `output`,
`errorCode`, `errorMessage`, `idempotencyKey`, `startedAt`, `finishedAt`.
*(planned)* token counts for AI steps.

### 2.4 Approval (planned)
`id` (`apr_…`), `runId`, `nodeId`, `stepSequence`, `message` (resolved), `status`
(`PENDING`, `APPROVED`, `REJECTED`, `CLOSED`), `decidedBy`, `decidedAt`.

## 3. Database schema

Managed only by Flyway (`src/main/resources/db/migration`); Hibernate runs with
`ddl-auto: validate`. Applied migrations are never edited.

### 3.1 `workflows` ✅ (V1, V2)
```sql
create table workflows (
    id                   text        primary key,
    name                 text        not null,
    description          text,
    published_definition jsonb,                      -- what triggers run
    draft_definition     jsonb,                      -- pending edits
    version              bigint      not null default 0,
    created_at           timestamptz not null default now(),
    updated_at           timestamptz not null default now(),
    constraint workflows_has_definition
        check (published_definition is not null or draft_definition is not null)
);
```

### 3.2 `runs` ✅ (V3)
```sql
create table runs (
    id                  text        primary key,
    workflow_id         text        not null references workflows (id),
    status              text        not null check (status in
                            ('QUEUED','RUNNING','WAITING_APPROVAL','SUCCEEDED','FAILED','CANCELLED')),
    trigger_type        text        not null check (trigger_type in ('MANUAL','WEBHOOK')),
    input               jsonb       not null,
    definition_snapshot jsonb       not null,
    version             bigint      not null default 0,
    created_at          timestamptz not null default now(),
    updated_at          timestamptz not null default now()
);
create index runs_workflow_id_created_at_idx on runs (workflow_id, created_at desc);
```

### 3.3 Execution columns ✅ (V4)
```sql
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

-- the claim query only ever looks at runnable runs: keep that index small
create index runs_claimable_idx on runs (next_run_at)
    where status in ('QUEUED', 'RUNNING');
```

### 3.4 `steps` ✅ (V4)
```sql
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
```
Token columns for AI steps arrive with the AI node.

### 3.5 `approvals` (planned)
```sql
create table approvals (
    id            text        primary key,
    run_id        text        not null references runs (id),
    node_id       text        not null,
    step_sequence int         not null,
    message       text        not null,
    status        text        not null check (status in ('PENDING','APPROVED','REJECTED','CLOSED')),
    decided_by    text,
    decided_at    timestamptz,
    created_at    timestamptz not null default now()
);
create index approvals_pending_idx on approvals (created_at) where status = 'PENDING';
create unique index approvals_one_pending_per_run on approvals (run_id) where status = 'PENDING';
```

## 4. API specification

Conventions: JSON with **snake_case** fields. Platform routes need
`Authorization: Bearer <token>`. Every error uses
`{"error": {"message": "...", "code": "...", "details": [...]}}`; `details` appears only when
there are several problems.

### 4.1 Workflows ✅
| Method & path | Body | Success | Errors |
|---|---|---|---|
| `GET /workflows` | — | `200` list of summaries | — |
| `GET /workflows/{id}` | — | `200` full workflow | `404 not_found` |
| `POST /workflows` | definition | `201` + `Location`, status `draft` | `422 invalid_definition`, `409 workflow_exists`, `400 invalid_json` |
| `PUT /workflows/{id}` | definition | `200`, draft replaced | `404`, `422 id_mismatch`/`invalid_definition`, `409 concurrent_modification` |
| `POST /workflows/{id}/publish` | — | `200`, status `published` | `404`, `422` with the validator's code (see §5) |

Summary item:
```json
{"id": "wf_expense_approval", "name": "Expense approval", "description": "...",
 "status": "published", "has_draft": false, "updated_at": "2026-12-11T16:10:25Z"}
```
Full workflow adds `published_definition`, `draft_definition`, `version`, `created_at`.
Webhook secrets in definitions are shown as `********`; sending `********` back on PUT keeps
the stored secret. Publishing with no pending draft is a no-op (`200`), so retries are safe.

### 4.2 Triggers and runs ✅
| Method & path | Auth | Body | Success | Errors |
|---|---|---|---|---|
| `POST /workflows/{id}/trigger` | token | `{"input": {...}}` (optional) | `202` | `404`, `409 workflow_not_published`, `400 invalid_input` |
| `POST /hooks/{id}` | `X-Relay-Secret` | any JSON (becomes `trigger.body`) | `202` | `404` (unknown, draft-only or non-webhook), `401 invalid_secret` |
| `GET /runs/{id}` | token | — | `200` | `404` |

Trigger response (with `Location: /runs/{id}`):
```json
{"run_id": "run_3f9c…", "status": "queued"}
```
Run response (a `wf_runaway` run stopped by its cap; snapshot and most steps elided):
```json
{"run_id": "run_3f9c…", "workflow_id": "wf_runaway", "status": "failed", "trigger": "manual",
 "input": {}, "current_node_id": "check_order", "steps_executed": 12, "max_steps": 12,
 "error": {"code": "step_cap_exceeded", "message": "Run exceeded limits.max_steps (12)"},
 "steps": [
   {"sequence": 1, "node_id": "check_order", "node_type": "http_request", "status": "succeeded",
    "attempts": 1, "input": {"method": "GET", "url": "http://localhost:9210/orders/ord_2001"},
    "output": {"status": 200, "body": {"status": "processing", "...": "..."}},
    "idempotency_key": "run_3f9c…:check_order:1", "started_at": "…", "finished_at": "…",
    "duration_ms": 9}],
 "definition_snapshot": {"...": "..."}, "created_at": "…", "started_at": "…", "finished_at": "…"}
```
*(planned)* token counts and `approval_id` on steps.

### 4.3 Planned endpoints
| Method & path | Purpose |
|---|---|
| `GET /runs?workflow_id=&status=` | Run history for the console |
| `POST /runs/{id}/cancel` | Cancel; `409` if already terminal |
| `GET /approvals?status=pending` | Pending approvals: `id`, `run_id`, `message` |
| `POST /approvals/{id}/approve` · `/reject` | Decide; `409` if already decided |

### 4.4 Status codes
| Status | Meaning | Codes |
|---|---|---|
| 400 | Request malformed | `invalid_json`, `invalid_input` |
| 401 | Missing/wrong credentials | `unauthorized`, `invalid_secret` |
| 404 | Unknown id or route | `not_found` |
| 405 | Wrong HTTP method | `method_not_allowed` |
| 409 | Conflicts with current state | `workflow_exists`, `workflow_not_published`, `concurrent_modification` |
| 415 | Not JSON | `unsupported_media_type` |
| 422 | Valid JSON, invalid definition | validator codes (§5), `id_mismatch` |
| 500 | Unexpected; details only in logs | `internal_error` |

## 5. Definition validation ✅

`DefinitionValidator.validate(JsonNode) → List<ValidationError>` walks the raw JSON tree (not
typed classes) so any malformed input produces clear errors, and every problem is reported in
one pass.

| Rule | Code |
|---|---|
| Definition is a JSON object with non-empty `id` and `name` | `invalid_definition` |
| `trigger.type` is in the catalog; its required config fields are present (webhook → `secret`) | `invalid_trigger` |
| `limits.max_steps`, if present, is an integer ≥ 1 | `invalid_limits` |
| `nodes` is a non-empty array; every node has an `id` | `invalid_definition` |
| Node ids are unique | `duplicate_node_id` |
| Node `type` is in the catalog | `invalid_node_type` |
| Required params present | `missing_param` |
| Param types match (`string`, `number`, `object`); enum values allowed (templates exempt); no unknown params | `invalid_param` |
| `condition` has `on_true` and `on_false`, no `next`; other nodes have only `next` | `invalid_edges` |
| `next` / `on_true` / `on_false` point to existing nodes | `dangling_reference` |
| `entry` points to an existing node | `invalid_entry` |

Backward jumps (loops) are **allowed**; the step cap bounds them at runtime. Drafts are saved
with only id and name checked; the full validation is the gate at publish.

## 6. Execution engine ✅ (approval gate and AI node planned)

### 6.1 Claiming a run ✅
A worker polls every second (`relay.worker.poll-interval`) and claims up to
`relay.worker.batch-size` runs in **one atomic statement**:

```sql
update runs
   set status = 'RUNNING',
       lease_owner = :worker,
       lease_until = now() + make_interval(secs => :leaseSeconds),
       started_at = coalesce(started_at, now()),
       version = version + 1                              -- fences off the previous holder
 where id in (select id from runs
               where status in ('QUEUED', 'RUNNING')
                 and next_run_at <= now()
                 and (lease_until is null or lease_until < now())   -- free, or its worker died
               order by next_run_at
               limit :batch
               for update skip locked)                    -- other workers skip these rows
returning id;
```
- `SKIP LOCKED` lets many workers claim concurrently without blocking each other or taking
  the same run (tested: 4 concurrent claimers, 40 runs, each claimed exactly once).
- Bumping `version` means a worker whose lease expired and was taken over fails its next save
  on the `@Version` check and stops, instead of overwriting the new owner's progress.
- Each claimed run executes on its own **virtual thread**; the poller keeps claiming batches
  until nothing is due.

### 6.2 Step loop ✅ (cancel and approval checks planned)
```
execute(run):
  loop:
    if run was cancelled                       → stop (status already CANCELLED)
    if run.stepsExecuted >= maxSteps           → fail(run, "step_cap_exceeded",
                                                      "Run exceeded limits.max_steps (N)")
    node = snapshot.nodes[run.currentNodeId]
    seq  = run.stepsExecuted + 1
    step = steps.find(run, seq) ?: steps.insert(run, seq, node, RUNNING)   // resume reuses it
    if catalog[node.type].requiresApproval and not approvedEarlier(run, seq)
                                               → fail(run, "approval_required", …)
    input  = templates.resolve(node.params, context(run))
    result = executorFor(node.type).execute(node, input, key(run, node, seq))   // with retries
    in ONE transaction:
        save step (output, status, attempt, timing, tokens)
        run.currentNodeId = next(node, result); run.stepsExecuted++
        renew lease
    switch result:
        Next(output, next)   → loop (next == null → SUCCEEDED)
        Wait(output, next, t)→ run.nextRunAt = now + t; release lease; return   // durable timer
        AwaitApproval        → (planned) create approval; WAITING_APPROVAL; release lease; return
        NodeFailure(e)       → step FAILED; run FAILED with e; return
```
**Persist, then advance:** the step result and the move to the next node commit together, so
after any crash the database says exactly which steps are done. No transaction is open while
a node calls out.

### 6.3 Crash windows ✅
| Worker dies… | What the next worker sees | Outcome |
|---|---|---|
| before calling the node | step `RUNNING`, no result | executes it; first real call |
| after a side effect, before saving | step `RUNNING`, no result | re-sends with the **same key**; receiver replays, no duplicate |
| after saving | step `SUCCEEDED`, run advanced | continues with the next node |
| during a delay | run parked with `next_run_at` | claimed when the delay ends |

Verified live: the app was hard-killed during `wf_slow_fulfillment`'s 20 s delay and restarted;
the run finished and `scripts/duplication_check.py` reported every side effect executed exactly
once. The "after a side effect, before saving" row is covered by an integration test.

### 6.4 Idempotency key ✅
`{run_id}:{node_id}:{sequence}`, sent as the `Idempotency-Key` header on every side-effect call
(`notify`, `order_action`, non-GET `http_request`).
- Same on every retry and every resume of the same step → the receiver deduplicates.
- Different on each loop pass (new `sequence`) → each pass is a genuine new effect.
- Never includes the attempt number: that would defeat deduplication.

### 6.5 Retries and timeouts ✅ (model provider planned)
| Setting | Value |
|---|---|
| Attempts per step | 3 (first try + 2 retries) |
| Backoff | 1 s, 2 s (exponential, `relay.worker.retry-backoff`) with ±20% jitter |
| Retried | timeouts, connection errors, HTTP 5xx, 429 |
| Not retried | other 4xx, template errors, invalid conditions, gate failures, AI schema failures (have their own single repair retry) |
| HTTP timeouts | connect 2 s, response 10 s |
| Model provider timeout | 30 s |

Retries reuse the step's idempotency key.

### 6.6 Templates ✅
- Syntax: `{{ path }}` with roots `trigger.body` and `nodes.<node_id>.output`, dot-separated.
- A value that is **exactly** one template keeps the referenced JSON type (number stays number);
  a template embedded in text is rendered as a string.
- An unresolvable path **fails the step** with `template_unresolved`; it never renders empty.
- No expressions, filters or arithmetic.

### 6.7 Node executors ✅ (`approval`, `order_action`, `ai` planned)
| Type | Behaviour | Side effect |
|---|---|---|
| `condition` | `equals`/`not_equals`/`contains` on strings; `greater_than`/`less_than` numeric (fails if not numbers). Output `{"result": bool}`; next = `on_true`/`on_false` | no |
| `delay` | Returns `Wait(seconds)`; the run is parked, no thread waits | no |
| `notify` | `email` → `POST {world}/email/send`; `chat` → `POST {world}/chat/message`. Targets come only from the definition | yes |
| `http_request` | Calls `url` with `method`, `headers`, `body`; output `{status, body}`; non-2xx fails the step | non-GET only |
| `approval` | Returns `AwaitApproval(message)` | no |
| `order_action` | `refund`/`replacement` on `{world}/orders/{id}/…`; gated by approval | yes |
| `ai` | See §6.8 | no |

`NodeExecutor` is one class with a `switch` over the node type: seven small node types don't
need an interface hierarchy. Until their phases land, `approval`, `order_action` and `ai` fail
the step with `node_type_not_supported`, so a sensitive action can never run ungated.

### 6.8 AI node
```
prompt   = resolve(node.params.prompt)
response = provider.complete(prompt, schema)          // 30 s timeout
errors   = jsonSchema.validate(response.json, node.params.output_schema)
if errors: response = provider.complete(prompt + validation errors, schema)   // one repair
           errors   = validate again
if errors: fail step "ai_output_invalid" (both attempts kept in the trace)
record tokens_prompt, tokens_completion; run.aiTokensUsed += total
```
`ModelProvider` is an interface: a real HTTP implementation for demos and a fake that returns
canned JSON in tests.

### 6.9 Approval gate
- `approval` node: inserts a `PENDING` approval, sets the run to `WAITING_APPROVAL`, releases
  the lease.
- Approve: approval → `APPROVED`, run → `RUNNING` with `next_run_at = now()` (claimable).
  Reject: approval → `REJECTED`, run → `CANCELLED`. Deciding twice → `409`.
- Before any `requires_approval` node, the engine queries for an `APPROVED` approval of this
  run with a lower `step_sequence`. No row, no execution, whatever the AI said.

## 7. Transactions and concurrency

| Operation | Boundary | Protection |
|---|---|---|
| Edit / publish workflow | one service method | `@Version` → `409 concurrent_modification` |
| Trigger | one insert | run and job are the same row |
| Claim | one statement | `FOR UPDATE SKIP LOCKED` + lease + version bump |
| Step completion | one transaction | step row + run advance commit together; `@Version` rejects a fenced-off worker |
| Approve / reject *(planned)* | one transaction | approval and run status change together; decided approvals → `409` |

`open-in-view` is off: no database connection outlives the service call.

## 8. Configuration

| Property | Default | Purpose |
|---|---|---|
| `relay.api-token` | `${RELAY_API_TOKEN:relay-dev-token}` | Platform bearer token |
| `relay.catalog-file` | `data/node_catalog.json` | Node catalog |
| `relay.seed.workflows-file` | `data/seed_workflows.json` | Seed workflows |
| `relay.worker.enabled` | `true` | Run the background poller (tests turn it off) |
| `relay.worker.poll-interval` | `1s` | Pause between polls when idle |
| `relay.worker.batch-size` | `10` | Runs claimed per poll |
| `relay.worker.lease` | `60s` | Longer than the slowest node with retries (3 × 10 s + backoff) |
| `relay.worker.retry-backoff` | `1s` | First retry wait; doubles per attempt |
| `relay.world-url` | `${MOCK_WORLD_URL:http://localhost:9210}` | External services for `notify` / `order_action` |
| JVM | `-Duser.timezone=UTC` | Servers run in UTC |

## 9. Testing strategy

| Layer | Tool | Examples |
|---|---|---|
| Unit | JUnit 5 + AssertJ | validator rules, catalog parsing, templates, node executors |
| Integration | Testcontainers (real Postgres 18) + `FakeWorld` | worker and engine: claims, retries, step cap, delays, crash resume |
| HTTP | `MockMvcTester` via `ApiTestSupport` | every endpoint, auth, errors, snapshot integrity, run trace |
| End-to-end | `scripts/smoke_test.py`, kill-and-resume drill + `scripts/duplication_check.py` | full lifecycle against the real mock world |

- All Spring tests share one cached context with the background worker **off**; tests call
  `RunWorker.drain()`, so execution is deterministic.
- `FakeWorld` is a test double on the JDK's built-in `HttpServer` (no extra dependency): it
  replays responses for repeated idempotency keys, counts real effects, and injects 503s.
