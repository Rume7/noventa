# 0009. Serve health and metrics on a private management port

- Status: Accepted
- Date: 2026-12-20

## Context

Nothing showed whether Noventa was up, whether it could reach its database, or whether it could validate tokens. Since [ADR 0008](0008-jwt-auth-with-keycloak-roles.md), Keycloak is a runtime dependency: if its key set is unreachable, every API request gets `401` while the process looks healthy.

Health probes and the Prometheus scraper cannot hold a Keycloak token, and the API port answers only its two routes ([ADR 0004](0004-strict-http-contract.md)). Opening actuator paths on that port would widen the public surface and need exceptions in both `ContractFilter` and Spring Security.

## Decision

- Add Spring Boot Actuator and the Micrometer Prometheus registry.
- Serve them on a separate management port, `MANAGEMENT_PORT` (default `9464`), with no token. Expose only `health` and `prometheus`. The API port is unchanged and answers `404` for `/actuator/**`.
- The management port must never be routed through the public proxy. Probes and the scraper reach it on the private network.
- A first security filter chain permits every request whose local socket port is the management port. It matches nothing if the management port equals the API port, so a misconfiguration cannot open the API.
- Liveness (`/actuator/health/liveness`) checks only the process. Readiness (`/actuator/health/readiness`) also checks the database and the issuer's JWK set (cached for 10 seconds, 2-second timeout), so an instance that cannot validate tokens is taken out of rotation instead of restarted.
- Business metrics use only labels from closed sets:

  | Metric | Labels |
  |---|---|
  | `noventa_events_stored_total` | `action`, `trigger` |
  | `noventa_events_rejected_total` | `reason`: `json`, `not_object`, `unknown_fields`, `invalid_field`, `action_rule`, `too_large` |
  | `noventa_auth_failures_total` | `status`: `401`, `403` |
  | `noventa_store_failures_total` | `operation`: `write`, `read` |
  | `noventa_store_writes_seconds` | none |

  Session, click, and place ids, raw validator messages, and caller identities never become labels.
- Meters live in the adapters (`WebMetrics`, `SqliteEventStore`). `domain` and `application` stay free of Micrometer, enforced by ArchUnit.

## Consequences

- Orchestrators get real liveness and readiness signals, and a Keycloak outage is visible as a readiness failure and a rising `401` count.
- Anyone who can reach port 9464 can read health and metrics. Neither carries personal data, but the port must stay private.
- One more port to configure in containers and probes.
- The readiness probe calls the issuer at most once per 10 seconds per instance.
- Reversal: remove the two dependencies, the `management` settings, the management security chain, `JwkSetHealthIndicator`, and the meters.
