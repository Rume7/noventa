# Architecture decision records

Each record captures one decision that is expensive to reverse: the context, what was decided, and what it costs. Records are not edited after they are accepted. To change a decision, add a new record that supersedes the old one, and mark the old one `Superseded by NNNN`.

| ADR | Decision | Status |
|---|---|---|
| [0001](0001-thin-hexagonal-architecture.md) | Thin hexagonal architecture with one domain module | Accepted |
| [0002](0002-sqlite-append-only-event-log.md) | SQLite as an append-only event log | Accepted |
| [0003](0003-spring-boot-4-on-java-25.md) | Spring Boot 4.1 on Java 25 | Accepted |
| [0004](0004-strict-http-contract.md) | Own the HTTP contract instead of using framework defaults | Accepted |
| [0005](0005-maven-wrapper-3-9-for-intellij.md) | Keep the Maven wrapper on 3.9.x | Accepted |
| [0006](0006-swagger-ui-local-only.md) | Serve Swagger UI and the OpenAPI spec only with the `local` profile | Accepted |
| [0007](0007-ci-supply-chain-pipeline.md) | Staged CI with a signed, verified image promotion on `main` | Accepted |
| [0008](0008-jwt-auth-with-keycloak-roles.md) | Require Keycloak-issued JWTs and authorize by realm role | Accepted |
| [0009](0009-private-management-port.md) | Serve health and metrics on a private management port | Accepted |

## Template

```markdown
# NNNN. Title

- Status: Proposed | Accepted | Superseded by NNNN
- Date: YYYY-MM-DD

## Context
What forces are at play, and what problem needs a decision.

## Decision
What we will do.

## Consequences
What gets easier, what gets harder, and how to reverse it.
```
