# 0001. Thin hexagonal architecture with one domain module

- Status: Accepted
- Date: 2026-12-19

## Context

The backend started as a handful of flat classes that mixed HTTP handling, validation, and SQL. It is moving to Spring Boot, and the storage is likely to change: SQLite now, possibly Postgres later. Observability and possibly a read side will follow.

The team is small. A full DDD treatment would be heavier than the problem: aggregates, repositories per entity, domain events, CQRS, a Maven module per layer. There is one use case and one entity.

## Decision

Use ports and adapters in one Maven module, separated by package:

- `domain.event`: the `Event` record and `EventValidator`. Pure Java, no framework imports.
- `application`: one inbound port (`RecordEvent`), one outbound port (`EventStore`), and the service that implements the use case.
- `adapter.web` and `adapter.persistence`: the only places that know about HTTP, JSON, Spring MVC, JDBC, or SQLite.
- `config`: explicit `@Bean` wiring, so domain and application classes carry no Spring annotations.

Dependencies point inward only. Adapters never import each other.

Not adopted: separate Maven modules, mapping layers between identical shapes, or interfaces for classes that have one implementation and no seam value. `EventValidator` is a static utility, not a port.

## Consequences

- Validation is tested as plain Java, with no Spring context (`EventValidatorTest`).
- Replacing SQLite means writing one new `EventStore` adapter and changing one bean. Nothing else moves.
- A new use case adds one port, one service, and one adapter entry point. That is a little more ceremony than a single controller would need.
- The layer rule is upheld by convention and review, not by the build. If it starts to erode, add an ArchUnit test or split into Maven modules.
- Reversible: collapsing the packages back together is a mechanical refactor.
