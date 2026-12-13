# Relay: AI Workflow Orchestrator

A durable workflow engine where AI can make judgment calls but can't break the rules.
Workflows run step by step in the background, survive worker crashes without
duplicating side effects, and never let model output skip a human approval.

> 🚧 Work in progress.

## Design documents

- [High-level design](docs/HLD.md): architecture, components, run lifecycle, durability and safety model
- [Low-level design](docs/LLD.md): modules, database schema, API specification, algorithms

## Web app

`./gradlew bootRun`, then open <http://localhost:8080> and create an account (username and
password). Scripts use the API token instead (`relay-dev-token` unless you set
`RELAY_API_TOKEN`). Start the mock world too
(`python scripts/mock_world.py`), so steps that notify or call HTTP have something to talk to.

- **Dashboard:** what's running, waiting and failing, and approvals you can decide in place.
- **Workflows:** each workflow's flow, how it starts (a Run button, or the webhook's curl), and
  its recent runs. **New workflow** opens the drag-and-drop builder: drag steps, connect them
  (conditions get true/false handles), fill each step's form, Validate, Publish.
- **Runs:** a live list; each run shows the path it took over the graph and a step timeline
  with input, output, retries and idempotency keys. Cancel, approve or reject from there.
- **Approvals:** the pending inbox and the decided history.

The app is a separate React client (`frontend/`, TypeScript) that uses only the public REST API.
Gradle downloads Node and builds it into the jar, so you don't need Node to run Relay. To work
on the frontend with hot reload: `cd frontend && npm install && npm run dev`, then open
<http://localhost:5173/app/> (it proxies `/api` to the Spring app on :8080).

## AI node credentials

The `ai` node calls a model through [OpenRouter](https://openrouter.ai) (default
`anthropic/claude-opus-5.5`). Copy `.env.example` to `.env` (git-ignored) and set
`OPENROUTER_API_KEY`, or set it as an environment variable; pick another model that supports
structured outputs with `RELAY_AI_MODEL`. Everything else runs without a key; an `ai` step
without one fails with `ai_not_configured`.

## Stack

Java 25 · Spring Boot 4.2 · Spring Data JPA (Hibernate 7) · PostgreSQL 18 · Flyway · Testcontainers · Docker

## Repository layout

| Path | Contents |
|---|---|
| `src/` | The Relay service (Java) and its tests |
| `data/` | Seed workflows, node catalog, sample payloads |
| `scripts/` | Mock external world, smoke test, duplication check, mock LLM provider (Python 3.9+) |
| `docs/` | Design documents (HLD, LLD) |
| `verification/` | Kill-and-resume drill script and its recorded results ([report](verification/kill-and-resume.md)) |

## Credits

The seed data in `data/` and the test harness in `scripts/` are taken unchanged from
[airtribe-projects/relay-capstone](https://github.com/airtribe-projects/relay-capstone).
Everything else is original work.
