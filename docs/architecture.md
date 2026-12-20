# Noventa architecture

This document describes what the Noventa backend is, how it is built, and why. It follows a trimmed [arc42](https://arc42.org) outline. Decisions with lasting consequences are recorded separately as [ADRs](adr/README.md); the HTTP contract is specified in [api.md](api.md).

## 1. Purpose and scope

Noventa helps visitors in Spain find a better place to go when their plan stops working: it is too hot, it is raining, the family is worn out. When the client app suggests an alternative place, it reports what happened to this backend.

The backend has one job: **accept product events from trusted callers, reject anything malformed, and append the valid ones to a durable log.** Those rows are later used to learn which suggestions work for which situations.

In scope:

- `POST /api/events`: validate and store one event.
- `GET /api/events/stats`: aggregate counts for operators.
- Bearer-token authentication and role-based authorization, with Keycloak as the identity provider.
- Health probes and Prometheus metrics on a private management port.
- A strict HTTP contract: every other path and method gets a fixed, small answer.

Out of scope today, deliberately:

- Reading or querying individual events over HTTP. Analysis happens offline against the SQLite file.
- Storing accounts, caller identities, payments, or any personal data. Keycloak owns identities; this service only checks tokens.
- Serving the client app or static files. Swagger UI is the only exception, and only with the `local` profile.
- Running Prometheus, Grafana, or Alertmanager in production. The repository ships their configuration (scrape config, alert rules with tests, and a dashboard) and a local stack in `compose.yaml`.

## 2. Drivers and constraints

| Driver | What it means for the design |
|---|---|
| **Privacy by construction** | The server stores only the eight fields it knows. Unknown keys are rejected rather than ignored, so a client bug cannot leak an IP address, user agent, or free text into storage. |
| **Data quality over volume** | Every field is checked against a closed set or a pattern. An invalid event is refused with a reason, never "fixed up". |
| **Small, cheap, and robust** | One process, one file database, no external services. It must run on a single small container and survive bad input. |
| **Abuse resistance** | Every request needs a signed token with the right role. Bodies are capped at 2 KB, rejected bodies are drained or the connection closed, and error responses never echo input. |
| **Maintainability by a small team** | Plain Spring Boot, a thin hexagonal layout, and few dependencies. No framework features that the team must learn for little gain. |

Constraints: Java 25 (Temurin), Spring Boot 4.1.x, Maven, Docker for deployment, GitHub Actions for CI.

## 3. Context

```mermaid
flowchart LR
  visitor([Visitor])
  user([Signed-in user])
  client[Noventa client app]
  bff[Client app backend<br/>BFF]
  service[Internal service]
  backend[Noventa backend<br/>Spring Boot]
  keycloak[Keycloak<br/>realm noventa]
  db[(events.sqlite)]
  operator([Analyst / admin])

  visitor --> client
  user --> client
  client --> bff
  bff -- "POST /api/events + token" --> backend
  client -- "POST /api/events + user token" --> backend
  service -- "POST /api/events + token" --> backend
  operator -- "GET /api/events/stats + token" --> backend
  bff & client & service & operator -. get tokens .-> keycloak
  backend -. JWK set .-> keycloak
  backend -- append row --> db
  operator -- "offline queries" --> db
```

Anonymous visitors never hold a token: the client app's backend posts their events with its own client-credentials token. Signed-in users and internal services use their own tokens. Operators read aggregate counts over HTTP and run detailed queries offline. The backend calls Keycloak only to fetch its public signing keys.

## 4. Solution strategy

- **Hexagonal (ports and adapters), kept thin.** The domain and use case know nothing about HTTP, JSON, Spring, or SQL. Adapters translate at the edges. See [ADR 0001](adr/0001-thin-hexagonal-architecture.md).
- **SQLite as an append-only log.** One file, one table, one writer. See [ADR 0002](adr/0002-sqlite-append-only-event-log.md).
- **Own the HTTP contract.** A servlet filter and a small JSON parser enforce exact status codes and body limits, instead of Spring's defaults. See [ADR 0004](adr/0004-strict-http-contract.md).
- **Tokens, not accounts.** Spring Security validates Keycloak JWTs and maps realm roles; nothing about the caller is stored. See [ADR 0008](adr/0008-jwt-auth-with-keycloak-roles.md).
- **Observability on the side.** Actuator health and Prometheus metrics on a separate, private port, so the public contract does not change. See [ADR 0009](adr/0009-private-management-port.md).
- **Current platform.** Spring Boot 4.1 on Java 25. See [ADR 0003](adr/0003-spring-boot-4-on-java-25.md).

## 5. Building blocks

```mermaid
flowchart TB
  subgraph web["adapter.web (inbound adapter)"]
    filter[ContractFilter]
    security["SecurityConfig<br/>KeycloakRoleConverter, AuthErrors"]
    controller[EventController]
    stats[EventStatsController]
    json[Json parser]
    advice[ServerErrorAdvice]
    metrics["WebMetrics, JwkSetHealthIndicator"]
  end
  subgraph app["application"]
    inport{{"RecordEvent<br/>(inbound port)"}}
    service[RecordEventService]
    statsport{{"ReadEventStats<br/>(inbound port)"}}
    statsservice[EventStatsService]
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

  filter --> security
  security --> controller
  security --> stats
  controller --> json
  controller --> inport
  stats --> statsport
  statsport -.implemented by.- statsservice
  statsservice --> outport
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
| `com.noventa.application` | The `RecordEvent` and `ReadEventStats` use cases, their ports, `EventCounts`, and `StoreException`. | `domain` |
| `com.noventa.adapter.web` | HTTP contract, security, body reading, JSON parsing, status mapping, OpenAPI docs, web metrics, the JWK set readiness check. | `application`, `domain`, Spring Web, Spring Security, Servlet API, springdoc / swagger annotations, Actuator health, Micrometer |
| `com.noventa.adapter.persistence` | SQLite implementation of `EventStore`, with its write timer and failure counters. | `application`, `domain`, Spring JDBC, sqlite-jdbc, Micrometer |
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

  participant A as Spring Security

  C->>F: POST /api/events
  F->>A: pass through (only the API routes)
  A->>A: validate JWT (signature, iss, aud, expiry), map realm roles
  alt no or invalid token / missing role
    A-->>C: 401 unauthorized / 403 forbidden (body drained)
  end
  A->>W: authenticated event-writer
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

`GET /api/events/stats` takes the same path through the filter and Spring Security (role `analyst` or `admin`), then `EventStatsController` asks `ReadEventStats` for counts grouped by action, party, energy, and trigger. A read failure answers `500 could not read`.

Any other request is answered by `ContractFilter` before Spring Security or Spring MVC runs, with or without a token: `405` for another method on `/api/events` or any non-GET request, `404` for any other GET. Its body is drained (up to 64 KB) or the stream closed, so keep-alive connections stay usable. The one exception is `GET` on the Swagger UI and OpenAPI paths, which the filter passes to springdoc only when the `local` profile turns API docs on.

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

**Error handling.** Domain rejections become `400` with the rule's message. Store failures become `StoreException`, mapped to `500 could not record` (or `500 could not read` for stats). Anything unexpected is caught by `ServerErrorAdvice` and answered `500 server error`. Stack traces and input are never returned to the client, and the process stays up.

**Concurrency.** Tomcat serves requests on many threads. `SqliteEventStore` serialises writes and the stats read with one lock, which matches SQLite's single-writer model and avoids `SQLITE_BUSY` errors at the cost of write throughput.

**Configuration.** `application.yaml` with environment overrides: `PORT` (default 4173), `EVENTS_DB` (default `data/events.sqlite`), and `NOVENTA_JWT_ISSUER_URI`, `NOVENTA_JWT_JWK_SET_URI`, `NOVENTA_JWT_AUDIENCE` (defaults: the local Keycloak in `compose.yaml` and `noventa-api`). The server binds `0.0.0.0`. An invalid `PORT` stops startup with a clear message. The `local` profile (`application-local.yaml`) only turns on springdoc's API docs and Swagger UI.

**Security.** Spring Security runs as an OAuth2 resource server. Every API request needs a JWT signed by a key from the configured JWK set, with the configured issuer and `noventa-api` in `aud`. `KeycloakRoleConverter` maps only the `event-writer`, `analyst`, and `admin` realm roles; `SecurityConfig` requires `event-writer` for `POST /api/events`, `analyst` or `admin` for `GET /api/events/stats`, and denies everything else. The server is stateless (no session, no cookies), so CSRF protection is off. `AuthErrors` keeps the contract shape: `401 unauthorized` or `403 forbidden` as plain text with `Cache-Control: no-store` and a `WWW-Authenticate: Bearer` header, after draining the body. Token claims are used for the decision and then dropped; nothing about the caller is logged or stored. The service holds no secret, only the issuer's public keys; the client secrets in `keycloak/noventa-realm.json` are for local development. TLS, rate limiting, and CORS belong to the reverse proxy or platform in front of the container. See [ADR 0008](adr/0008-jwt-auth-with-keycloak-roles.md).

**API docs.** Swagger UI (`/swagger-ui.html`) and the OpenAPI spec (`/v3/api-docs`) are for local testing only. They are off unless the `local` profile is active, so the Docker image and any default run never expose them. `ContractFilter` lets `GET` on those paths through only when `springdoc.api-docs.enabled` is true; otherwise they answer `404 not found`. Spring Security permits them without a token, and the spec declares a `bearer-jwt` scheme so **Authorize** in Swagger UI accepts a pasted token. OpenAPI annotations live only in `adapter.web` (`EventController`, the documentation-only `EventRequest` record, `ApiDocsConfig`); `domain` and `application` stay free of them. See [ADR 0006](adr/0006-swagger-ui-local-only.md).

**Observability.** Actuator and Micrometer run on the management port (`MANAGEMENT_PORT`, default 9464), which needs no token and must stay private. Only `health` and `prometheus` are exposed; the API port answers `404` for `/actuator/**`. A first Spring Security chain permits requests whose local socket port is the management port, and matches nothing if that port equals the API port. Liveness checks only the process; readiness adds the database and the issuer's JWK set (`JwkSetHealthIndicator`, cached 10 s, 2 s timeout), so an instance that cannot validate tokens leaves rotation instead of being restarted. The same check is exported as the `noventa_jwks_up` gauge so Prometheus can alert on it. Business counters (`noventa_events_stored_total`, `noventa_events_rejected_total`, `noventa_auth_failures_total`, `noventa_store_failures_total`) and the `noventa_store_writes_seconds` timer use only labels from closed sets; ids and raw validator messages never become labels. Meters live in the adapters; ArchUnit keeps Micrometer out of `domain` and `application`. See [ADR 0009](adr/0009-private-management-port.md).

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
  keycloak[Keycloak]
  prometheus[Prometheus, Grafana, probes<br/>private network]
  internet((Internet)) --> proxy --> jar
  jar --> vol
  jar -. JWK set .-> keycloak
  prometheus -- ":9464 /actuator" --> jar
```

- The multi-stage `Dockerfile` builds with the Maven wrapper on `eclipse-temurin:25-jdk` and runs on `eclipse-temurin:25-jre`. Both base images are pinned by digest. The runtime image uses Spring Boot's jar layers and runs as a non-root user.
- `/app/data` must be a persistent volume, or events are lost when the container is replaced.
- **Run exactly one instance.** SQLite on a shared volume does not support multiple writers across hosts. Horizontal scaling needs [a different store](#11-evolution).
- CI (`.github/workflows/ci.yml`) runs on Temurin 25 for every pull request and every push to `main`:
  - policy checks (including `promtool` checks of the Prometheus config and unit tests of the alert rules), then three parallel stages: build, format and unit tests (including ArchUnit rules for this layout); dependency and license review; CodeQL and Gitleaks
  - integration tests (with locally signed tokens), the OpenAPI contract diff, a JaCoCo coverage floor, and `HttpCheck` against the packaged jar with a token from Keycloak started by `compose.yaml`, followed by its readiness probe and a metrics scrape
  - on `main` only: the image is pushed to GHCR as `sha-<commit>`, scanned with Trivy, described by CycloneDX SBOMs, signed with Cosign, and given build provenance. It is tagged `main` only after the signature and attestations verify. See [ADR 0007](adr/0007-ci-supply-chain-pipeline.md).

## 10. Risks and technical debt

| Item | Impact | Mitigation |
|---|---|---|
| Single instance, single file | No horizontal scale; host loss can lose data not yet backed up. | Back up the volume. Move to Postgres when one instance is not enough (ADR 0002). |
| No schema migrations | The first column change will be manual and risky. | Add Flyway with the first schema change. |
| No request logs | Individual failures are hard to trace; metrics show only totals. | Add structured access logs without ids or tokens when an incident needs them. |
| Management port exposure | Anyone who reaches 9464 reads health and metrics. | Keep it off the public proxy; bind it to the private network. |
| No rate limiting in the app | A flood of valid events fills the disk. | Rate-limit at the proxy; consider a per-IP limit if exposed directly. |
| Hand-written JSON parser | Less battle-tested than Jackson; duplicate keys keep the last value. | Small and covered by tests; the 2 KB cap bounds its input. Revisit if the contract grows (ADR 0004). |
| Keycloak is a runtime dependency | The JWK set must be reachable for the first token check after startup and after key rotation; until then every request gets `401`. | Keys are cached; run Keycloak highly available, or front its certs endpoint with a cache. |
| BFF client secret | A leaked secret lets anyone post events. | Keep it in the platform's secret store, rotate it, and rate-limit at the proxy. |
| Maven wrapper pinned to 3.9.x | Misses Maven 3.10 fixes. | Unpin when IntelliJ supports 3.10 (ADR 0005). |

## 11. Evolution

Planned in order, each step only when it is needed:

1. **Observability.** Done: health probes and Prometheus metrics on a private port ([ADR 0009](adr/0009-private-management-port.md)), alert rules with `promtool` tests, and a provisioned Grafana dashboard. Next: an Alertmanager with real receivers wherever Noventa is deployed.
2. **Migrations.** Flyway, starting from the current schema as baseline.
3. **Store swap.** A `PostgresEventStore` adapter implementing the same `EventStore` port. The domain, use case, and web adapter do not change, which is the point of the hexagonal layout.
4. **Read side.** `GET /api/events/stats` covers aggregate counts. If analysts need live queries beyond that, add a separate read model or export job rather than a query API on this write path.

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
| BFF | Backend for frontend: the client app's own server, which holds a client secret and calls Noventa for anonymous visitors. |
| Realm role | A role defined in the Keycloak realm and carried in the token's `realm_access.roles`. |
