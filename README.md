# Relay: AI Workflow Orchestrator

A durable workflow engine where AI can make judgment calls but can't break the rules.
Workflows run step by step in the background, survive worker crashes without
duplicating side effects, and never let model output skip a human approval.

> 🚧 Work in progress. See the [one-pager](docs/Relay-One-Pager.pdf) for the approach and build plan.

## Stack

Java 25 · Spring Boot 4 · Spring Data JPA (Hibernate 7) · PostgreSQL 18 · Flyway · Testcontainers · Docker

## Repository layout

| Path | Contents |
|---|---|
| `data/` | Seed workflows, node catalog, sample payloads (from the capstone pack, unchanged) |
| `scripts/` | Mock world, smoke test, duplication check, mock LLM provider (from the capstone pack, unchanged, Python 3.9+) |
| `docs/` | One-pager, problem statement, API contract, data model, implementation and evaluation guides |

## Credits

`data/`, `scripts/`, and the pack docs in `docs/` (`API_CONTRACT.md`, `DATA_MODEL.md`,
`EVALUATION_GUIDE.md`, `IMPLEMENTATION_GUIDE.md`, `RELAY_PROBLEM_STATEMENT.md`,
`CAPSTONE_PACK_README.md`) come from the Airtribe capstone pack
[airtribe-projects/relay-capstone](https://github.com/airtribe-projects/relay-capstone)
at commit `fe30f4a`. Everything else is original work.
