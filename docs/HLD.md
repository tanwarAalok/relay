# Relay: High-Level Design

> **Status.** Workflow definitions, publishing, triggers, run snapshots, the worker, the
> execution engine (deterministic nodes, retries, step cap, durable delays, crash recovery),
> approvals with the sensitive-node gate, cancellation, the AI node and the web app are implemented.
> Items still to come are marked **(planned)**.
>
> Detailed schema, API and algorithms: [LLD.md](LLD.md).

## 1. Purpose

Operations teams run processes like *"a refund request arrives → look up the order → classify
it → get a manager's approval → issue the refund → tell the customer"*. Scripts that do this
break halfway: a crash can issue the refund twice, or never. Adding an AI step makes it
riskier, because model output can be malformed or manipulated by prompt injection.

Relay runs such processes as **workflows**: graphs of typed nodes, triggered by a webhook or
an API call, executed step by step in the background with a complete trace.

## 2. Requirements

### Functional
| # | Requirement | Status |
|---|---|---|
| F1 | Define workflows as typed nodes with branching; draft → publish lifecycle | ✅ |
| F2 | Validate definitions against a node catalog before they can run | ✅ |
| F3 | Trigger runs from webhooks (per-workflow secret) and a manual API | ✅ |
| F4 | Each run executes a snapshot of the definition taken at trigger time | ✅ |
| F5 | Execute runs asynchronously on a worker; persist every step | ✅ |
| F6 | Deterministic nodes: `http_request`, `condition`, `delay`, `notify` | ✅ |
| F7 | `ai` node whose output is validated against a JSON schema | ✅ |
| F8 | `approval` node pauses a run until a human approves or rejects | ✅ |
| F9 | Sensitive nodes (`order_action`) never run without an approval | ✅ |
| F12 | Cancel a run: immediately if idle, between steps if executing | ✅ |
| F10 | Full trace per run: inputs, outputs, attempts, timing, AI tokens | ✅ |
| F11 | Web app: dashboard, workflows, drag-and-drop builder, live run traces, approvals | ✅ |

### Non-functional
| Quality | Target |
|---|---|
| **Durability** | A killed worker resumes a run from its last completed step |
| **Exactly-once side effects** | No external action repeats after crashes or retries |
| **Safety** | Approval gates and a max-step cap enforced by the engine, independent of model output |
| **Responsiveness** | Triggers return immediately (`202`); execution never happens in the request |
| **Bounded calls** | Every external call (HTTP services, model provider) has a timeout |
| **Design throughput** | 10 runs/s, 100 runs in flight, 1 s polling (a target, not yet measured) |
| **Secret hygiene** | Webhook secrets and API keys never appear in responses, traces or logs |

## 3. System context

```mermaid
flowchart LR
    builder([Builder / Operator / Approver]) -- "REST API (bearer token)<br/>web app (session cookie)" --> relay
    caller([External system]) -- "POST /hooks/{id}<br/>(X-Relay-Secret)" --> relay
    relay[["Relay"]]
    relay -- "http_request, notify,<br/>order_action" --> world([External services<br/>email, chat, orders, HTTP APIs])
    relay -- "ai node (OpenRouter)" --> llm([LLM provider])
    relay <--> db[(PostgreSQL)]
```

## 4. Architecture

One codebase, deployed as **two kinds of process** that share the database:

- **API process:** REST endpoints, and it serves the web app's static files. Validates, stores, enqueues. Never executes nodes.
- **Worker process:** claims queued runs from Postgres and executes them. Today the worker runs
  inside the API process (`relay.worker.enabled`); splitting them is a deployment setting, not
  a code change.

```mermaid
flowchart TB
    subgraph API["API process"]
        auth[Auth filter<br/>bearer token]
        wfapi[Workflow API]
        runapi[Run & trigger API]
        hook[Webhook endpoint]
        apprapi[Approval API]
        console["Web app<br/>(React, served at /app)"]
    end

    subgraph Core["Domain modules"]
        catalog[Node catalog<br/>in memory]
        validator[Definition validator]
        wfsvc[Workflow service]
        runsvc[Run service]
    end

    subgraph Worker["Worker process"]
        poller[Claimer<br/>SKIP LOCKED + lease]
        engine[Execution engine<br/>step loop, step cap, gates]
        nodes[Node executors<br/>condition, delay, notify, http_request,<br/>approval, order_action, ai]
        templ[Template resolver]
        adapter["Model adapter<br/>(OpenRouter chat completions)"]
    end

    db[(PostgreSQL<br/>workflows, runs,<br/>steps, approvals)]

    auth --> wfapi & runapi & apprapi
    wfapi --> wfsvc --> validator --> catalog
    runapi --> runsvc
    hook --> runsvc
    wfsvc --> db
    runsvc --> db
    poller --> db
    poller --> engine --> nodes
    nodes --> templ
    nodes --> adapter
    engine --> db
```

### Components
| Component | Responsibility | Status |
|---|---|---|
| Auth filter | Bearer token on platform routes; webhooks and health exempt | ✅ |
| Node catalog | Node and trigger types, params, `side_effect`, `requires_approval`; loaded once at startup | ✅ |
| Definition validator | Checks a definition against the catalog; reports every problem with a code | ✅ |
| Workflow service | Drafts, edits, publishing (draft kept alongside the published definition) | ✅ |
| Run service | Manual and webhook triggers; creates queued runs with a definition snapshot | ✅ |
| Claimer | Picks runnable runs with `FOR UPDATE SKIP LOCKED` and leases them | ✅ |
| Execution engine | Runs one node at a time, persists each step, enforces the step cap and approval gate, honours cancel requests | ✅ |
| Node executors | One per node type; side-effect nodes send idempotency keys | ✅ |
| Approval service | Approve / reject: approval, step and run change in one transaction | ✅ |
| Model adapter | One chat-completions call with a JSON-schema response format via OpenRouter; tests point it at a fake endpoint | ✅ |
| Web app | Standalone React client of the public REST API: dashboard, workflows, drag-and-drop builder (React Flow), live run traces, approvals | ✅ |

## 5. Key flows

### 5.1 Publish a workflow ✅
```mermaid
sequenceDiagram
    actor B as Builder
    participant API
    participant V as Validator
    participant DB as Postgres
    B->>API: POST /workflows (definition)
    API->>DB: save as draft
    API-->>B: 201 draft
    B->>API: POST /workflows/{id}/publish
    API->>V: validate draft against catalog
    alt invalid
        V-->>API: all problems (codes)
        API-->>B: 422 {"error": {...}}
    else valid
        API->>DB: draft becomes published definition
        API-->>B: 200 published
    end
```
Editing a published workflow writes a **draft alongside** it; the published definition keeps
serving triggers until the draft is published.

### 5.2 Trigger a run ✅
```mermaid
sequenceDiagram
    actor C as Caller
    participant API
    participant DB as Postgres
    C->>API: POST /hooks/{id} + X-Relay-Secret (or POST /workflows/{id}/trigger)
    API->>DB: load workflow
    API->>API: published? webhook? secret matches (constant time)?
    API->>DB: insert run (QUEUED, input, snapshot without secret)
    API-->>C: 202 {"run_id", "status": "queued"}
```

### 5.3 Execute a run ✅
```mermaid
sequenceDiagram
    participant W as Worker
    participant DB as Postgres
    participant X as External service
    W->>DB: claim runnable run (SKIP LOCKED), set lease
    loop until end, pause, or failure
        W->>W: step cap check, approval gate check
        W->>W: resolve templates for the current node
        W->>X: execute node (side effects carry Idempotency-Key)
        X-->>W: result
        W->>DB: one transaction: save step + advance current node + count step
        W->>DB: renew lease
    end
    W->>DB: final status (succeeded / failed) or park (delay / waiting_approval)
```

### 5.4 Crash recovery ✅
1. A worker dies mid-run. Its **lease** expires.
2. Another worker claims the run and reads its persisted steps.
3. It resumes at the node after the last completed step.
4. If a side effect was in flight when the worker died, it is **re-sent with the same
   idempotency key**; the receiver replays its stored response instead of acting twice.

Verified by a live kill-and-resume drill (hard kill during a 20 s delay, restart,
`duplication_check.py`: every side effect exactly once) and by integration tests.

## 6. Run state machine

```mermaid
stateDiagram-v2
    [*] --> queued: trigger
    queued --> running: worker claims
    running --> running: step completes / delay elapses
    running --> waiting_approval: approval node
    waiting_approval --> running: approved
    waiting_approval --> cancelled: rejected
    running --> succeeded: no next node
    running --> failed: node fails after retries,<br/>invalid AI output, step cap
    queued --> cancelled: cancel
    running --> cancelled: cancel (between steps)
    waiting_approval --> cancelled: cancel
    succeeded --> [*]
    failed --> [*]
    cancelled --> [*]
```
States are stored exactly as the API reports them: `queued`, `running`, `waiting_approval`,
`succeeded`, `failed`, `cancelled`. A database CHECK constraint keeps any other value out.

## 7. Data model (overview)

```mermaid
erDiagram
    WORKFLOW ||--o{ RUN : "triggers"
    RUN ||--o{ STEP : "trace"
    RUN ||--o{ APPROVAL : "gates"
    WORKFLOW {
        text id PK
        jsonb published_definition "what triggers run"
        jsonb draft_definition "work in progress"
    }
    RUN {
        text id PK
        text workflow_id FK
        text status
        jsonb input
        jsonb definition_snapshot "copy at trigger time"
    }
    STEP {
        text run_id FK
        int sequence
        text node_id
        text status
        jsonb input
        jsonb output
        text idempotency_key
    }
    APPROVAL {
        text id PK
        text run_id FK
        text node_id
        text status
    }
```
Full columns, constraints and indexes: [LLD §3](LLD.md#3-database-schema).

## 8. Durability and exactly-once side effects

- **PostgreSQL is both the system of record and the work queue.** A queued run *is* the job,
  so creating a run and enqueuing it happen in one transaction: nothing can be saved but never
  queued, or queued but never saved.
- **Persist, then advance.** Each step's result is saved in the same transaction that moves the
  run to its next node.
- **Leases:** a claimed run carries `lease_until`; a dead worker's runs become claimable again
  when the lease expires. Each claim bumps the run's version, so a worker that lost its lease
  can't overwrite the new owner's progress.
- **Exactly-once is at-least-once plus idempotency.** A crash can always happen after a side
  effect fired and before it was recorded. Every side-effect call therefore carries the key
  `{run_id}:{node_id}:{sequence}`: identical on every retry and resume of that step, different
  for each pass through a loop. The receiver deduplicates on it.
- **Durable timers:** `delay` parks the run in the database (`next_run_at`) instead of holding a
  thread, so it survives restarts; `approval` parks it in `waiting_approval` until decided.

## 9. AI safety model

| Threat | Defence | Status |
|---|---|---|
| Malformed model output | Validate against the node's `output_schema`; one retry with the validation error; then fail the step | ✅ |
| Prompt injection asking to skip approval | The engine checks for an **approved approval row** before any `requires_approval` node. The model has no way to create that row | ✅ (tested with the injection payload) |
| Injection redirecting messages | Notification targets come from the workflow definition, never from model output | ✅ (by construction) |
| Runaway loops | `limits.max_steps` checked by the engine before every node | ✅ |
| Model or service hangs | Timeouts on every external call; failures retried with backoff | ✅ (model: 30 s) |

| Runaway AI spend | `limits.max_ai_tokens` checked before every `ai` node; every billed call counts | ✅ |

The rule behind all of these: **the model suggests, the engine decides.**

## 10. Security

- **Platform API:** `Authorization: Bearer <token>`, compared in constant time. Health check
  and webhooks are exempt. ✅
- **Webhooks:** per-workflow secret in `X-Relay-Secret`, compared in constant time. Unknown,
  draft-only and non-webhook workflows all return the same 404, so callers can't probe which
  workflow ids exist. ✅
- **Secret hygiene:** secrets are write-only in the API (masked in responses; sending the mask
  back keeps the stored value) and stripped from run snapshots. ✅
- **Web app accounts:** people sign up with a username and password. Only a BCrypt hash is
  stored; an unknown username and a wrong password get the same error and take the same time,
  so usernames can't be probed by sign-in. Signing in gives a session cookie (HttpOnly,
  SameSite=Strict, never in URLs, re-issued at sign-in), and approvals record who decided.
  Every account can build, operate and approve: roles are future work. No sign-in rate limit
  yet (add one before exposing it publicly).
  The hosted demo turns on a shared `demo` account (`relay.demo-user`) behind a one-click
  button. It has a random password nobody knows, so there's no password to publish. Anyone can
  use it, so treat everything in it as public.
  The API accepts that session only with an `X-Relay-Client` header, which a cross-site page
  can't send: the CSRF defence. ✅
- **Errors** never expose internals: unexpected failures return a generic 500 and are logged. ✅

## 11. Deployment

```mermaid
flowchart LR
    subgraph Host
        api1[Relay API]
        w1["Relay worker"]
        w2["Relay worker"]
    end
    lb([Clients / webhooks]) --> api1
    api1 --> pg[(PostgreSQL 18)]
    w1 --> pg
    w2 --> pg
    w1 & w2 --> ext([External services, LLM])
```
- Local development: `docker compose` runs Postgres; Spring Boot starts it automatically.
- Container image: a multi-stage `Dockerfile` builds the jar (frontend included) on a JDK and
  runs it on a JRE as a non-root user, with layered jar contents so a code change re-ships only
  the application layer. The `prod` profile reads the port, database and secrets from the
  environment and marks the session cookie Secure. `docker compose --profile app up` runs the
  whole stack: app, Postgres and mock world as separate containers.
- Free hosting (Render, `render.yaml`): one free web service plus one free Postgres. The
  default `demo` image target bundles the mock world into the app container, because free
  services sleep when idle and can't receive private traffic, so a separate mock world would be
  asleep or unreachable when a run calls it. The JVM heap is sized from the container limit
  (512 MB on the free plan; the app uses about 300 MB).
- API and worker are the same artifact started in different modes, so they always agree on
  the schema and the code.
- Workers scale horizontally: `SKIP LOCKED` lets several claim different runs without blocking.

## 12. Technology choices

| Area | Choice | Main alternative | Why |
|---|---|---|---|
| Language / framework | Java 25, Spring Boot 4.2 | Node.js / TypeScript | Transactions and concurrency depth; virtual threads for I/O-bound workers |
| Store and queue | PostgreSQL 18 (`SKIP LOCKED`) | Kafka, RabbitMQ, Redis | Run state and job in one transaction; delays and approvals are simple queries |
| Persistence | Spring Data JPA (Hibernate 7) | Plain JDBC | Standard mapping; JSONB columns; optimistic locking via `@Version` |
| Schema | Flyway migrations | Hibernate auto-DDL | Versioned, reviewable, immutable once applied |
| Tests | JUnit 5 + Testcontainers | H2 in-memory DB | Real Postgres behaviour (JSONB, locking) in every test |

## 13. Known limitations

- Polling adds up to one poll interval of latency before a run starts (planned mitigation:
  `LISTEN/NOTIFY` wake-ups).
- One database is the single scaling point; fine for the design target, not for very high volume.
- One shared API token; no per-user identities or roles.
- Definition history is a per-run snapshot, not numbered versions.
- Webhook request size is not yet limited.
