# Backend Agent Guide

Loaded together with the root `../CLAUDE.md` (the teaching rules live there).

**Start here:** @CONTEXT.md, the living map of the backend. Read it instead of scanning the code.

## Stack

- Java + Spring Boot (versions pinned in `CONTEXT.md` once set up)
- PostgreSQL, Redis, RabbitMQ (D-034).
- Opened in IntelliJ IDEA.

## Conventions

- Layering: `controller → service → repository`. Controllers stay thin; business logic goes in services.
- DTOs at the API boundary. Never expose JPA entities.
- DB schema changes only through Flyway migrations.
- Tests: unit tests for services, Testcontainers for integration tests.
- Comments explain **why**, not what.

## Keep CONTEXT.md updated

When structure, endpoints, schema or the run commands change, update `CONTEXT.md` in the same session.
