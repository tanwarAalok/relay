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
│   ├── ApiToken                the platform token for scripts, constant-time check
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
│   ├── RunService               manual + webhook triggers, snapshots, run + trace view, cancel
│   └── RunController, HookController, RunResponse
├── engine/       worker and execution
│   ├── RunWorker                poller; SKIP LOCKED claim + lease; virtual thread per run
│   ├── RunEngine                step loop, step cap, retries, persist-then-advance
│   ├── NodeExecutor             one method per node type, dispatched by a switch
│   ├── NodeOutcome, NodeFailure what a node returns / how it fails (retryable or not)
│   ├── TemplateResolver         {{trigger.body.x}}, {{nodes.id.output.y}}
│   └── WorkerProperties         relay.worker.* settings
├── approval/     human decisions
│   ├── Approval (entity), ApprovalRepository
│   ├── ApprovalService          approve / reject: approval + step + run in one transaction
│   └── ApprovalController       GET /approvals, approve, reject
└── ai/           the ai node
    ├── AiStep                   prompt → validated JSON; one repair attempt
    ├── ChatModel                one OpenRouter chat-completions call, JSON-schema response format
    ├── OutputSchemas            schema subset the API enforces; the rest is checked locally
    ├── TokenUsage, AiFailure    tokens billed per step, failed calls included
    └── AiProperties             relay.ai.* settings
(api/ also holds SessionController: sign-up and sign-in for browsers, and WebAppConfig: serves /app/)
(user/ holds User, UserRepository and UserService: accounts with BCrypt password hashes)

frontend/          the web app: React + TypeScript, Vite, React Router, TanStack Query, Tailwind
├── api.ts         typed client of the REST API (session cookie + X-Relay-Client header)
├── pages/         Dashboard, Workflows, WorkflowDetail, WorkflowEditor, Runs, RunDetail, Approvals, Login
├── Builder.tsx    drag-and-drop canvas (React Flow), palette, inspector, Validate / Save / Publish
├── FlowView.tsx   read-only graph; for a run, colours steps by outcome and highlights the path taken
├── graph.ts       definition ⇄ canvas nodes/edges, rename, dagre auto-layout (unit-tested)
└── StepNode.tsx, ParamField.tsx, RunDialog.tsx, ui.tsx, format.ts
```

**Dependency rule:** `run → workflow → catalog`; `approval → run`; `engine → approval, run,
catalog`. Nothing depends on `engine`, and `run` never depends on `approval` (closing a cancelled
run's approval is one SQL statement in `RunRepository`). Services throw `common` exceptions; only `api` maps them to HTTP.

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
| `errorCode`, `errorMessage` | | Why it failed or was cancelled (`cancelled`, `approval_rejected`) |
| `cancelRequested` | `boolean` | Set by cancel while a worker holds the run; read-only for the entity |
| `startedAt`, `finishedAt` | `Instant?` | First claim; terminal status |
| `aiTokensUsed` | `long` | Sum over AI steps, capped by `limits.max_ai_tokens` |

Behaviour: `advance(next, lease)`, `parkUntil(t)`, `awaitApproval()`, `resume()`, `succeed()`,
`fail(code, message)`, `cancel(code, reason)`,
`stepCapReached()` (`limits.max_steps`, default 100).

### 2.3 Step ✅
One row per node execution; together they form the run's trace. Written as `RUNNING` before
the node runs, so a resumed run finds it and reuses its idempotency key.
`runId`, `sequence` (1, 2, 3… in execution order), `nodeId`, `nodeType`, `status`
(`RUNNING`, `WAITING`, `SUCCEEDED`, `FAILED`), `attempts`, `input` (params after templates),
`output`, `errorCode`, `errorMessage`, `idempotencyKey`, `approvalId`, `startedAt`, `finishedAt`.
An approval step is `WAITING` until decided; its output is then
`{"decision", "decided_by", "decided_at"}`.
AI steps also record `inputTokens` and `outputTokens`, summed over every billed call (retries
and the repair included).

### 2.4 Approval ✅
`id` (`apr_` + 16 hex), `runId`, `nodeId`, `stepSequence`, `message` (resolved), `status`
(`PENDING`, `APPROVED`, `REJECTED`, `CLOSED`), `decidedBy`, `decidedAt`, `version`.
`decide()` is final: deciding a non-pending approval throws `409 approval_already_decided`.
`CLOSED` = the run was cancelled while waiting.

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
V6 adds `steps.input_tokens`, `steps.output_tokens` (int, null for non-AI steps) and
`runs.ai_tokens_used` (bigint, default 0).

### 3.5 `approvals` and cancellation ✅ (V5)
```sql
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

-- steps: status gains 'WAITING'; approval steps link to their approval
alter table steps add column approval_id text references approvals (id);
-- runs: set by POST /runs/{id}/cancel while a worker is executing the run
alter table runs add column cancel_requested boolean not null default false;
```

### 3.6 `users` ✅ (V8)
```sql
create table users (
    id            text        primary key,       -- usr_<16 hex>
    username      text        not null unique,   -- stored lowercase
    password_hash text        not null,          -- BCrypt
    created_at    timestamptz not null default now()
);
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
Approval steps also carry `approval_id`; AI steps carry `input_tokens` and `output_tokens`.
The run carries `ai_tokens_used`.

### 4.3 Approvals and cancellation ✅
| Method & path | Body | Success | Errors |
|---|---|---|---|
| `GET /approvals?status=pending` | — | `200` array (status defaults to `pending`; also `approved`, `rejected`, `closed`) | `400 invalid_status` |
| `GET /approvals/{id}` | — | `200` | `404` |
| `POST /approvals/{id}/approve` | `{"decided_by": "..."}` (optional) | `200`; run resumes | `404`, `409 approval_already_decided` |
| `POST /approvals/{id}/reject` | same | `200`; run ends `cancelled` (`approval_rejected`) | `404`, `409` |
| `POST /runs/{id}/cancel` | — | `200` cancelled now, or `202` with `cancel_requested: true` | `404`, `409 run_already_finished` |

Approval item:
```json
{"id": "apr_7f2c…", "run_id": "run_…", "node_id": "finance_gate",
 "message": "Expense of $250 from dev1@example.com: Conference ticket", "status": "pending",
 "decided_by": null, "decided_at": null, "created_at": "…"}
```
A signed-in user is always recorded as `decided_by` (the body can't override it). The bearer
token has no user behind it, so a script may name the decider in the body, else `demo-approver`.

### 4.4 Endpoints for clients and the web app ✅
| Method & path | Purpose |
|---|---|
| `GET /runs?workflow_id=&status=&limit=` | Runs newest first, summaries only (limit 1–200, default 50) |
| `DELETE /workflows/{id}` | Deletes the workflow and its runs, steps and approvals (FK cascades); 409 `workflow_has_active_runs` while a run is queued, running or waiting |
| `GET /catalog` | Node and trigger types with their params (builders render forms from it) |
| `POST /workflows/validate` | The publish validator without saving: `{valid, errors}` |
| `POST /auth/signup` | `{username, password}` → `201` and a session; `400 invalid_username` / `invalid_password`, `409 username_taken` |
| `GET / POST /auth/demo` | Only when `relay.demo-user` is set (the hosted demo), else `404`: GET names the shared demo account, POST signs in to it (created on first use with a random password nobody knows) |
| `POST / GET / DELETE /auth/session` | Sign in with `{username, password}` (`401 invalid_credentials`), read the current user, sign out. The session is an HttpOnly, SameSite=Strict cookie |
| `GET /app/**` | The web app; paths without a file extension get `index.html` (client-side routes) |

A session authorizes an API call only together with the `X-Relay-Client` header. A cross-site page
can't add a custom header without a CORS preflight, which isn't allowed, so a session cookie alone
never authorizes anything (CSRF), on top of SameSite=Strict. Scripts keep using the bearer token.

The builder saves canvas positions in the definition's `layout` field (`{node_id: {x, y}}`);
the validator and engine ignore it. Definitions without one are laid out with dagre.

### 4.5 Status codes
| Status | Meaning | Codes |
|---|---|---|
| 400 | Request malformed | `invalid_json`, `invalid_input`, `invalid_status` |
| 401 | Missing/wrong credentials | `unauthorized`, `invalid_secret` |
| 404 | Unknown id or route | `not_found` |
| 405 | Wrong HTTP method | `method_not_allowed` |
| 409 | Conflicts with current state | `workflow_exists`, `workflow_not_published`, `concurrent_modification`, `approval_already_decided`, `run_not_waiting`, `run_already_finished` |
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

## 6. Execution engine ✅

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

### 6.2 Step loop ✅
```
execute(run):
  loop:
    if cancel_requested (separate query)       → cancel(run); stop
    if run.stepsExecuted >= maxSteps           → fail(run, "step_cap_exceeded",
                                                      "Run exceeded limits.max_steps (N)")
    node = snapshot.nodes[run.currentNodeId]
    seq  = run.stepsExecuted + 1
    step = steps.find(run, seq) ?: steps.insert(run, seq, node, RUNNING)   // resume reuses it
    if catalog[node.type].requiresApproval and not approvedEarlier(run, seq)
                                               → step FAILED, run FAILED "approval_required"; stop
    input  = templates.resolve(node.params, context(run))
    result = executorFor(node.type).execute(node, input, key(run, node, seq))   // with retries
    in ONE transaction:
        save step (output, status, attempt, timing, tokens)
        run.currentNodeId = next(node, result); run.stepsExecuted++
        renew lease
    switch result:
        Next(output, next)   → loop (next == null → SUCCEEDED)
        Wait(output, next, t)→ run.nextRunAt = now + t; release lease; return   // durable timer
        AwaitApproval(msg)   → insert PENDING approval; step WAITING; run WAITING_APPROVAL;
                               release lease; return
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

### 6.5 Retries and timeouts ✅
| Setting | Value |
|---|---|
| Attempts per step | 3 (first try + 2 retries) |
| Backoff | 1 s, 2 s (exponential, `relay.worker.retry-backoff`) with ±20% jitter |
| Retried | timeouts, connection errors, HTTP 5xx, 429 |
| Not retried | other 4xx, template errors, invalid conditions, gate failures, AI schema failures (have their own single repair retry) |
| HTTP timeouts | connect 2 s, response 10 s |
| Model call timeout | 30 s; no client-side retries, so the engine's three attempts are the only ones |

Retries reuse the step's idempotency key.

### 6.6 Templates ✅
- Syntax: `{{ path }}` with roots `trigger.body` and `nodes.<node_id>.output`, dot-separated.
- A value that is **exactly** one template keeps the referenced JSON type (number stays number);
  a template embedded in text is rendered as a string.
- An unresolvable path **fails the step** with `template_unresolved`; it never renders empty.
- No expressions, filters or arithmetic.

### 6.7 Node executors ✅
| Type | Behaviour | Side effect |
|---|---|---|
| `condition` | `equals`/`not_equals`/`contains` on strings; `greater_than`/`less_than` numeric (fails if not numbers). Output `{"result": bool}`; next = `on_true`/`on_false` | no |
| `delay` | Returns `Wait(seconds)`; the run is parked, no thread waits | no |
| `notify` | `email` → `POST {world}/email/send`; `chat` → `POST {world}/chat/message`. Targets come only from the definition | yes |
| `http_request` | Calls `url` with `method`, `headers`, `body`; output `{status, body}`; non-2xx fails the step | non-GET only |
| `approval` | Returns `AwaitApproval(message)` | no |
| `order_action` | `POST {world}/orders/{order_id}/refund` (optional `amount_usd`) or `/replacement`; the order id is encoded as one path segment (it may come from user input). Runs only past the gate (§6.9) | yes |
| `ai` | See §6.8 | no |

`NodeExecutor` is one class with a `switch` over the node type: seven small node types don't
need an interface hierarchy. Outbound calls are given a `URI`, not a `String`: `RestClient` treats
a String as a URI template and would encode it a second time.

### 6.8 AI node ✅
```
if run.aiTokensUsed >= limits.max_ai_tokens: fail "ai_token_budget_exceeded"
prompt, schema = resolve(node.params)
reply  = model(prompt, response_format = subset(schema))     // 30 s timeout
errors = validate(reply, schema)                              // full schema, draft 2020-12
if errors: reply  = model(prompt, reply, "did not match: " + errors)    // one repair
           errors = validate(reply, schema)
if errors: fail "ai_output_invalid"
step.tokens += every billed call; run.aiTokensUsed += total   // failed calls count too
```
- **Gateway:** OpenRouter's OpenAI-compatible `POST {base}/chat/completions` over Spring's
  `RestClient` (no SDK), default model `anthropic/claude-opus-5.5` (`RELAY_AI_MODEL`). The
  request sets `response_format: {type: json_schema, json_schema: {strict: true, schema}}` and
  `provider.require_parameters: true`, so OpenRouter routes only to providers that honour the
  schema instead of silently dropping it.
- **Structured output:** providers enforce a JSON Schema subset, and OpenRouter doesn't promise
  exact compliance on every endpoint. `OutputSchemas.forApi` drops what
  it can't enforce (`maxLength`, `minimum`, `pattern`…) and closes every object
  (`additionalProperties: false`); the full schema is validated locally with networknt. So the
  repair attempt exists for exactly the constraints the API couldn't apply.
- **Failures:** 408/429/5xx and network errors (timeouts included) are retryable
  (`ai_http_<status>`, `ai_unreachable`), also when OpenRouter reports the error inside a 200.
  402 (out of credits) and other 4xx are permanent. `finish_reason: content_filter` or a
  `refusal` → `ai_refused`; `length` → `ai_output_truncated`; no key → `ai_not_configured`.
- **Credentials:** `OPENROUTER_API_KEY`. Only `ai` steps need it.
- **Tests:** `relay.ai.base-url` points the real adapter at a fake `/chat/completions` in `FakeWorld`.

### 6.9 Approval gate ✅
- `approval` node: inserts a `PENDING` approval, marks the step `WAITING`, advances the run past
  the node, sets it to `WAITING_APPROVAL` and releases the lease. All in one transaction.
- Approve: approval → `APPROVED`, step → `SUCCEEDED` with the decision, run → `RUNNING` with
  `next_run_at = now()` (claimable). Reject: approval → `REJECTED`, run → `CANCELLED`
  (`approval_rejected`). One transaction; deciding twice → `409`.
- Before any `requires_approval` node, the engine queries for an `APPROVED` approval of this
  run with a lower `step_sequence`. No row: the step fails with `approval_required` and nothing
  is called, whatever any node output says. An unknown node type counts as sensitive.

### 6.10 Cancellation ✅
```
cancel(run):
  terminal?                                        → 409 run_already_finished
  UPDATE … SET CANCELLED, version+1 WHERE id = ? AND (QUEUED or WAITING_APPROVAL
         or RUNNING with no live lease)            → 1 row: close pending approval; 200
  UPDATE … SET cancel_requested = true WHERE RUNNING → 1 row: 202 (engine stops before next node)
  otherwise (finished meanwhile)                   → 409
```
- Each update is a conditional compare-and-set, so cancel can't race a claim.
- The version bumps (run and approval) make a racing approve or a slow worker fail its save
  instead of overwriting the cancellation.
- `cancel_requested` is not written by the entity (`updatable = false`), so a worker saving the
  run can't wipe a request it hasn't seen. The engine reads it with its own query; reloading the
  whole run would replace the version the worker holds and defeat fencing.

## 7. Transactions and concurrency

| Operation | Boundary | Protection |
|---|---|---|
| Edit / publish workflow | one service method | `@Version` → `409 concurrent_modification` |
| Trigger | one insert | run and job are the same row |
| Claim | one statement | `FOR UPDATE SKIP LOCKED` + lease + version bump |
| Step completion | one transaction | step row + run advance commit together; `@Version` rejects a fenced-off worker |
| Approve / reject | one transaction | approval, step and run change together; decided → `409`; `@Version` on approval and run |
| Cancel | conditional updates | compare-and-set on status/lease; version bumps fence racing writers |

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
| HTTP | `MockMvcTester` via `ApiTestSupport` | every endpoint, auth, errors, snapshot integrity, run trace, approvals, gate, cancel |
| End-to-end | `scripts/smoke_test.py`, kill-and-resume drill + `scripts/duplication_check.py` | full lifecycle against the real mock world |

- All Spring tests share one cached context with the background worker **off**; tests call
  `RunWorker.drain()`, so execution is deterministic.
- `FakeWorld` is a test double on the JDK's built-in `HttpServer` (no extra dependency): it
  replays responses for repeated idempotency keys, counts real effects, and injects 503s.
