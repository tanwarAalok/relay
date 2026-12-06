# Relay: AI Workflow Orchestrator

A durable workflow engine where AI can make judgment calls but can't break the rules.
Workflows run step by step in the background, survive worker crashes without
duplicating side effects, and never let model output skip a human approval.

> 🚧 Work in progress.

## Design documents

- [High-level design](docs/HLD.md): architecture, components, run lifecycle, durability and safety model
- [Low-level design](docs/LLD.md): modules, database schema, API specification, algorithms

## Console

`./gradlew bootRun`, then open <http://localhost:8080/console> and sign in with the API token
(`relay-dev-token` locally). Workflows, runs with their live step trace, and the approval inbox.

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
