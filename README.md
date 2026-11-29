# Relay: AI Workflow Orchestrator

A durable workflow engine where AI can make judgment calls but can't break the rules.
Workflows run step by step in the background, survive worker crashes without
duplicating side effects, and never let model output skip a human approval.

> 🚧 Work in progress. See the [one-pager](docs/Relay-One-Pager.pdf) for the approach.

## Design documents

- [High-level design](docs/HLD.md): architecture, components, run lifecycle, durability and safety model
- [Low-level design](docs/LLD.md): modules, database schema, API specification, algorithms

## Stack

Java 25 · Spring Boot 4.2 · Spring Data JPA (Hibernate 7) · PostgreSQL 18 · Flyway · Testcontainers · Docker

## Repository layout

| Path | Contents |
|---|---|
| `src/` | The Relay service (Java) and its tests |
| `data/` | Seed workflows, node catalog, sample payloads |
| `scripts/` | Mock external world, smoke test, duplication check, mock LLM provider (Python 3.9+) |
| `docs/` | One-pager and design documents |

## Credits

The seed data in `data/` and the test harness in `scripts/` are taken unchanged from
[airtribe-projects/relay-capstone](https://github.com/airtribe-projects/relay-capstone).
Everything else is original work.
