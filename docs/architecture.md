# Noventa architecture

This document describes what the Noventa backend is, how it is built, and why. It follows a trimmed [arc42](https://arc42.org) outline. Decisions with lasting consequences are recorded separately as [ADRs](adr/README.md); the HTTP contract is specified in [api.md](api.md).

## 1. Purpose and scope

Noventa helps visitors in Spain find a better place to go when their plan stops working: it is too hot, it is raining, the family is worn out. When the client app suggests an alternative place, it reports what happened to this backend.

The backend has one job: **accept product events from the client, reject anything malformed, and append the valid ones to a durable log.** Those rows are later used to learn which suggestions work for which situations.

In scope:

- `POST /api/events`: validate and store one event.
- A strict HTTP contract: every other path and method gets a fixed, small answer.

Out of scope today, deliberately:

- Reading or querying events over HTTP. Analysis happens offline against the SQLite file.
- Accounts, authentication, payments, or any personal data.
- Serving the client app or static files. Swagger UI is the only exception, and only with the `local` profile.
- Operational metrics (see [Evolution](#11-evolution)).

## 2. Drivers and constraints

| Driver | What it means for the design |
|---|---|
| **Privacy by construction** | The server stores only the eight fields it knows. Unknown keys are rejected rather than ignored, so a client bug cannot leak an IP address, user agent, or free text into storage. |
| **Data quality over volume** | Every field is checked against a closed set or a pattern. An invalid event is refused with a reason, never "fixed up". |
| **Small, cheap, and robust** | One process, one file database, no external services. It must run on a single small container and survive bad input. |
| **Abuse resistance** | The endpoint is public. Bodies are capped at 2 KB, oversized bodies are drained or the connection closed, and error responses never echo input. |
| **Maintainability by a small team** | Plain Spring Boot, a thin hexagonal layout, and few dependencies. No framework features that the team must learn for little gain. |

Constraints: Java 25 (Temurin), Spring Boot 4.1.x, Maven, Docker for deployment, GitHub Actions for CI.

## 3. Context

```mermaid
flowchart LR
  visitor([Visitor])
  client[Noventa client app]
  backend[Noventa backend<br/>Spring Boot]
  db[(events.sqlite)]
  analyst([Analyst])

  visitor --> client
  client -- "POST /api/events (JSON)" --> backend
  backend -- append row --> db
  analyst -- "offline queries" --> db
```

The client is the only producer. Nothing reads from the backend over the network.

## 4. Solution strategy

- **Hexagonal (ports and adapters), kept thin.** The domain and use case know nothing about HTTP, JSON, Spring, or SQL. Adapters translate at the edges. See [ADR 0001](adr/0001-thin-hexagonal-architecture.md).
- **SQLite as an append-only log.** One file, one table, one writer. See [ADR 0002](adr/0002-sqlite-append-only-event-log.md).
- **Own the HTTP contract.** A servlet filter and a small JSON parser enforce exact status codes and body limits, instead of Spring's defaults. See [ADR 0004](adr/0004-strict-http-contract.md).
- **Current platform.** Spring Boot 4.1 on Java 25. See [ADR 0003](adr/0003-spring-boot-4-on-java-25.md).

## 5. Building blocks

```mermaid
flowchart TB
  subgraph web["adapter.web (inbound adapter)"]
    filter[ContractFilter]
    controller[EventController]
    json[Json parser]
    advice[ServerErrorAdvice]
  end
  subgraph app["application"]
    inport{{"RecordEvent<br/>(inbound port)"}}
    service[RecordEventService]
    outport{{"EventStore<br/>(outbound port)"}}
  end
  subgraph domain["domain.event"]
    validator[EventValidator]
    event[Event]
  end
  subgraph persistence["adapter.persistence (outbound adapter)"]
    store[SqliteEventStore]
  end
  config[config.NoventaConfig]

  filter --> controller
  controller --> json
  controller --> inport
  inport -.implemented by.- service
  service --> validator
  validator --> event
  service --> outport
  outport -.implemented by.- store
  config -. wires .-> service
  config -. wires .-> store
```

| Package | Responsibility | May depend on |
|---|---|---|
| `com.noventa.domain.event` | `Event` record and `EventValidator` rules. Pure Java. | JDK only |
| `com.noventa.application` | The `RecordEvent` use case, its ports, and `StoreException`. | `domain` |
| `com.noventa.adapter.web` | HTTP contract, body reading, JSON parsing, status mapping, OpenAPI docs. | `application`, `domain`, Spring Web, Servlet API, springdoc / swagger annotations |
| `com.noventa.adapter.persistence` | SQLite implementation of `EventStore`. | `application`, `domain`, Spring JDBC, sqlite-jdbc |
| `com.noventa.config` | Creates the `DataSource`, store, and use case beans. | everything |
| `com.noventa` | `NoventaApplication` entry point; `HttpCheck` contract probe. | Spring Boot |

**Dependency rule:** arrows point inward. `domain` imports nothing from the other packages; `application` imports only `domain`; adapters never import each other. The domain and application classes carry no Spring annotations, so `config` wires them explicitly.

## 6. Runtime view: recording an event

```mermaid
sequenceDiagram
  participant C as Client
  participant F as ContractFilter
  participant W as EventController
  participant S as RecordEventService
  participant V as EventValidator
  participant DB as SqliteEventStore

  C->>F: POST /api/events
  F->>W: pass through (only this method and path)
  W->>W: check Content-Length ≤ 2048, read body, decode strict UTF-8
  W->>W: Json.parse
  alt bad length, encoding or JSON
    W-->>C: 400 invalid json / 413 body too large
  end
  W->>S: record(parsed)
  S->>V: validate(parsed)
  alt rejected
    S-->>W: Result(error)
    W-->>C: 400 <reason>
  else accepted
    S->>DB: insert(event)
    alt write fails
      DB-->>S: StoreException
      W-->>C: 500 could not record
    else stored
      W-->>C: 204
    end
  end
```

Any other request is answered by `ContractFilter` before Spring MVC runs: `405` for another method on `/api/events` or any non-GET request, `404` for any other GET. Its body is drained (up to 64 KB) or the stream closed, so keep-alive connections stay usable. The one exception is `GET` on the Swagger UI and OpenAPI paths, which the filter passes to springdoc only when the `local` profile turns API docs on.

## 7. Data

One table, created on startup if missing:

| Column | Type | Notes |
|---|---|---|
| `id` | integer primary key | SQLite rowid |
| `ts` | text, not null | server time, UTC, `yyyy-MM-ddTHH:mm:ss.SSSZ` |
| `session_id` | text, not null | client session, 8–64 of `[a-zA-Z0-9_-]` |
| `click_id` | text | set for `click_out`, null for `view` |
| `party` | text | `solo`, `couple`, `family` |
| `energy` | text | `high`, `steady`, `done` |
| `trigger` | text | `ask`, `heat`, `rain`, `nearby` |
| `place_id` | text | `[a-z0-9_]+` |
| `alternative_id` | text | `[a-z0-9_]+` or null; required for `click_out` |
| `action` | text, not null | `view`, `click_out` |

Rows are never updated or deleted by the application. The timestamp is the server's, so client clocks cannot skew the data.

There are no migrations yet; the schema is `create table if not exists`. The first schema change must introduce a migration tool (see [Risks](#10-risks-and-technical-debt)).

## 8. Cross-cutting concerns

**Validation.** Done once, in the domain. Rules: closed sets for `party`, `energy`, `trigger`, `action`; patterns for ids; `alternative_id` must be present (it may be null); `click_out` needs both `alternative_id` and `click_id`; `view` must not send `click_id`. The first failing rule is returned as the error.

**Error handling.** Domain rejections become `400` with the rule's message. Store failures become `StoreException`, mapped to `500 could not record`. Anything unexpected is caught by `ServerErrorAdvice` and answered `500 server error`. Stack traces and input are never returned to the client, and the process stays up.

**Concurrency.** Tomcat serves requests on many threads. `SqliteEventStore` serialises writes with a lock, which matches SQLite's single-writer model and avoids `SQLITE_BUSY` errors at the cost of write throughput.

**Configuration.** `application.yaml` with environment overrides: `PORT` (default 4173) and `EVENTS_DB` (default `data/events.sqlite`). The server binds `0.0.0.0`. An invalid `PORT` stops startup with a clear message. The `local` profile (`application-local.yaml`) only turns on springdoc's API docs and Swagger UI.

**Security.** No authentication: the endpoint accepts anonymous telemetry by design, which is why the input is so tightly constrained. TLS, rate limiting, and CORS belong to the reverse proxy or platform in front of the container. No secrets are needed; `.env` holds only the two settings above and is gitignored.

**API docs.** Swagger UI (`/swagger-ui.html`) and the OpenAPI spec (`/v3/api-docs`) are for local testing only. They are off unless the `local` profile is active, so the Docker image and any default run never expose them. `ContractFilter` lets `GET` on those paths through only when `springdoc.api-docs.enabled` is true; otherwise they answer `404 not found`. OpenAPI annotations live only in `adapter.web` (`EventController`, the documentation-only `EventRequest` record, `ApiDocsConfig`); `domain` and `application` stay free of them. See [ADR 0006](adr/0006-swagger-ui-local-only.md).

**Native access.** `sqlite-jdbc` loads a native library. The jar manifest, test runs, and IDE run configuration enable native access, which Java 25 will otherwise eventually block.

## 9. Deployment

```mermaid
flowchart LR
  subgraph host["Container host"]
    proxy[TLS proxy / platform router]
    subgraph container["noventa container (eclipse-temurin:25-jre)"]
      jar["java -jar noventa.jar :4173"]
    end
    vol[("volume /app/data<br/>events.sqlite")]
  end
  internet((Internet)) --> proxy --> jar
  jar --> vol
```

- The multi-stage `Dockerfile` builds with the Maven wrapper on `eclipse-temurin:25-jdk` and runs on `eclipse-temurin:25-jre`. Both base images are pinned by digest. The runtime image uses Spring Boot's jar layers and runs as a non-root user.
- `/app/data` must be a persistent volume, or events are lost when the container is replaced.
- **Run exactly one instance.** SQLite on a shared volume does not support multiple writers across hosts. Horizontal scaling needs [a different store](#11-evolution).
- CI (`.github/workflows/ci.yml`) runs on Temurin 25 for every pull request and every push to `main`:
  - policy checks, then three parallel stages: build, format and unit tests (including ArchUnit rules for this layout); dependency and license review; CodeQL and Gitleaks
  - integration tests, the OpenAPI contract diff, a JaCoCo coverage floor, and `HttpCheck` against the packaged jar
  - on `main` only: the image is pushed to GHCR as `sha-<commit>`, scanned with Trivy, described by CycloneDX SBOMs, signed with Cosign, and given build provenance. It is tagged `main` only after the signature and attestations verify. See [ADR 0007](adr/0007-ci-supply-chain-pipeline.md).

## 10. Risks and technical debt

| Item | Impact | Mitigation |
|---|---|---|
| Single instance, single file | No horizontal scale; host loss can lose data not yet backed up. | Back up the volume. Move to Postgres when one instance is not enough (ADR 0002). |
| No schema migrations | The first column change will be manual and risky. | Add Flyway with the first schema change. |
| No metrics or request logs | Outages and error spikes are invisible. | Add Actuator and Micrometer with a Prometheus endpoint. |
| No rate limiting in the app | A flood of valid events fills the disk. | Rate-limit at the proxy; consider a per-IP limit if exposed directly. |
| Hand-written JSON parser | Less battle-tested than Jackson; duplicate keys keep the last value. | Small and covered by tests; the 2 KB cap bounds its input. Revisit if the contract grows (ADR 0004). |
| Maven wrapper pinned to 3.9.x | Misses Maven 3.10 fixes. | Unpin when IntelliJ supports 3.10 (ADR 0005). |

## 11. Evolution

Planned in order, each step only when it is needed:

1. **Observability.** Spring Boot Actuator (`/actuator/health`) plus Micrometer with a Prometheus registry, scraped by Prometheus and charted in Grafana. Business counters use only low-cardinality labels such as `action` and `trigger`, never `session_id` or `place_id`. `ContractFilter` must allow the actuator paths.
2. **Migrations.** Flyway, starting from the current schema as baseline.
3. **Store swap.** A `PostgresEventStore` adapter implementing the same `EventStore` port. The domain, use case, and web adapter do not change, which is the point of the hexagonal layout.
4. **Read side.** If analysts need live queries, add a separate read model or export job rather than a query API on this write path.

## Glossary

| Term | Meaning |
|---|---|
| Event | One report from the client: a visitor saw or clicked a suggestion. |
| Party | Who is travelling: solo, couple, family. |
| Energy | How much energy they have left: high, steady, done. |
| Trigger | Why the suggestion appeared: the visitor asked, heat, rain, or proximity. |
| Place / alternative | The place the visitor was at or considering, and the place suggested instead. |
| View / click out | The suggestion was shown / the visitor followed it. |
| Port | An interface owned by the application that an adapter implements or calls. |
