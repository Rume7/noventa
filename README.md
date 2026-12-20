# Noventa

Noventa is the event backend for the Noventa client app. It accepts `POST /api/events`, validates each event strictly, and appends it to a SQLite log for offline analysis. Operators read aggregate counts from `GET /api/events/stats`. Every request needs a JWT from Keycloak, and access is decided by realm role. It is a Spring Boot 4.1.4 service on Java 25.

## Documentation

| Document | What it covers |
|---|---|
| [Architecture](docs/architecture.md) | Purpose, drivers, building blocks, runtime flow, data model, deployment, risks, and the evolution plan |
| [HTTP API](docs/api.md) | Authentication, fields, validation rules, status codes, and examples for both endpoints |
| [Decision records](docs/adr/README.md) | Why hexagonal, SQLite, Spring Boot 4 on Java 25, the strict HTTP contract, the Maven 3.9 pin, local-only Swagger UI, the CI pipeline, JWT auth with Keycloak roles, and the private management port |

## Layout

```text
src/main/java/com/noventa
├── domain/event          Event and EventValidator (pure Java)
├── application           RecordEvent and ReadEventStats use cases and the EventStore port
├── adapter/web           HTTP contract, security, body handling, JSON parsing, OpenAPI docs
├── adapter/persistence   SQLite implementation of EventStore
└── config                Spring wiring
```

Dependencies point inward: adapters depend on `application`, which depends on `domain`. See [ADR 0001](docs/adr/0001-thin-hexagonal-architecture.md).

## Run locally

Requires Temurin 25 and Docker. The Maven wrapper downloads Maven 3.9.16. `./mvnw verify` does not need Keycloak; the tests sign their own tokens.

```text
./mvnw verify
docker compose up --wait keycloak
java -jar target/noventa.jar
```

`compose.yaml` runs Keycloak on <http://localhost:8080> (admin console login `admin` / `admin`) with the `noventa` realm, its clients, and three dev users: `visitor`, `analyst`, and `admin`, each with the same password as the username. These credentials are for local development only. [Getting a token locally](docs/api.md#getting-a-token-locally) shows how to call the API.

| Variable | Default | Purpose |
|---|---|---|
| `PORT` | `4173` | HTTP port; the server binds `0.0.0.0` |
| `EVENTS_DB` | `data/events.sqlite` | SQLite file; parent folders are created |
| `NOVENTA_JWT_ISSUER_URI` | `http://localhost:8080/realms/noventa` | Required `iss` of every token |
| `NOVENTA_JWT_JWK_SET_URI` | `http://localhost:8080/realms/noventa/protocol/openid-connect/certs` | Where the signing keys are fetched |
| `NOVENTA_JWT_AUDIENCE` | `noventa-api` | Required entry in `aud` |
| `MANAGEMENT_PORT` | `9464` | Private port for health probes and Prometheus metrics |

Set all three `NOVENTA_JWT_*` variables outside local development. `.env` holds local values and is gitignored. The service itself holds no secret: it only needs the issuer's public keys.

## Health and metrics

Health and metrics are served on the management port (`9464`), not the API port, and need no token. Keep that port private: never route it through the public proxy. See [ADR 0009](docs/adr/0009-private-management-port.md).

| Path | Use |
|---|---|
| `/actuator/health/liveness` | Liveness probe: the process is running. |
| `/actuator/health/readiness` | Readiness probe: the database answers and Keycloak's signing keys can be fetched. `503` when either fails. |
| `/actuator/health` | Both groups' components. |
| `/actuator/prometheus` | Prometheus scrape: JVM, HTTP server, and Noventa metrics. |

Noventa's own metrics:

| Metric | Labels |
|---|---|
| `noventa_events_stored_total` | `action`, `trigger` |
| `noventa_events_rejected_total` | `reason`: `json`, `not_object`, `unknown_fields`, `invalid_field`, `action_rule`, `too_large` |
| `noventa_auth_failures_total` | `status`: `401`, `403` |
| `noventa_store_failures_total` | `operation`: `write`, `read` |
| `noventa_store_writes_seconds` | none (timer: count, sum, max) |

Labels come only from closed sets; session, click, and place ids never appear.

```text
curl -s http://127.0.0.1:9464/actuator/health/readiness
curl -s http://127.0.0.1:9464/actuator/prometheus | grep ^noventa_
```

`noventa_jwks_up` (1 or 0) mirrors the readiness check on Keycloak's signing keys, so alerts can use it.

### Local dashboard and alerts

`compose.yaml` also runs Prometheus and Grafana, provisioned from files in this repository:

```text
docker compose up --wait          # Keycloak, Prometheus, Grafana
java -jar target/noventa.jar      # on the host; Prometheus scrapes host.docker.internal:9464
```

| URL | What |
|---|---|
| <http://localhost:3000> | Grafana. The **Noventa** dashboard is the home page; anonymous viewers can read it, and `admin` / `admin` can edit. |
| <http://localhost:9090/alerts> | Prometheus alert rules and their state. |
| <http://localhost:9090/targets> | Whether the Noventa scrape is up. |

| File | Purpose |
|---|---|
| [`prometheus/prometheus.yml`](prometheus/prometheus.yml) | Scrape config: every 15 s from the management port. |
| [`prometheus/alerts.yml`](prometheus/alerts.yml) | Alert rules (below). |
| [`prometheus/alerts.test.yml`](prometheus/alerts.test.yml) | `promtool` unit tests for every rule; CI runs them. |
| [`grafana/dashboards/noventa.json`](grafana/dashboards/noventa.json) | The dashboard: health, events, rejections, auth failures, HTTP, store, and JVM. |
| [`grafana/provisioning/`](grafana/provisioning) | The Prometheus data source and the dashboard folder. |

| Alert | Fires when | Severity |
|---|---|---|
| `NoventaDown` | The scrape fails for 1 minute. | page |
| `NoventaCannotValidateTokens` | `noventa_jwks_up` is 0 for 2 minutes; every API call gets `401`. | page |
| `NoventaStoreFailures` | Any store failure in 5 minutes. | page |
| `NoventaUnauthorizedSpike` | More than one `401` per second for 10 minutes. | ticket |
| `NoventaHighRejectionRatio` | Over 20% of event bodies rejected for 15 minutes. | ticket |
| `NoventaSlowWrites` | Average write over 100 ms for 10 minutes. | ticket |

Locally, alerts show in Prometheus only; nothing is sent. In production, point Prometheus at an Alertmanager that routes `page` and `ticket` to your on-call and issue tracker. Edit the dashboard in Grafana, export it with **Export > Save to file**, and commit it over `grafana/dashboards/noventa.json`: provisioned dashboards cannot be saved from the UI.

## Try it in Swagger UI

Swagger UI and the OpenAPI spec are off by default, including in Docker. Start the server with the `local` profile to turn them on:

```text
java -jar target/noventa.jar --spring.profiles.active=local
SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run
```

Get a token (see [Getting a token locally](docs/api.md#getting-a-token-locally)), open <http://127.0.0.1:4173/swagger-ui.html>, select **Authorize**, and paste it. Expand `POST /api/events`, pick the `view` or `click_out` example, then use **Try it out** and **Execute**. A stored event answers `204`. The spec is at `/v3/api-docs`. See [ADR 0006](docs/adr/0006-swagger-ui-local-only.md).

## Docker

```text
docker build -t noventa .
docker run --rm -p 4173:4173 -p 127.0.0.1:9464:9464 -v noventa-data:/app/data \
  -e NOVENTA_JWT_JWK_SET_URI=http://host.docker.internal:8080/realms/noventa/protocol/openid-connect/certs \
  noventa
```

Inside the container, `localhost` is the container itself, so point the JWK set at the host's Keycloak. Leave the issuer as is: it must match the `iss` that Keycloak writes into tokens, which is `http://localhost:8080/realms/noventa`.

Mount a volume on `/app/data`, or events are lost when the container is replaced. Run a single instance only: SQLite supports one writer.

The image runs as a non-root user (uid 10001) and uses Spring Boot's layered jar, so a code change rebuilds only the small application layer. Every commit on `main` is published, signed, as `ghcr.io/rume7/noventa:sha-<commit>`, and the newest one that passes every check is also tagged `ghcr.io/rume7/noventa:main`.

## Quality gate

`./mvnw verify` runs the same checks locally as CI: the google-java-format check, unit and ArchUnit tests (`*Test`), server tests (`*IT`), the OpenAPI contract diff against [`docs/openapi.json`](docs/openapi.json), and the JaCoCo coverage floor. Run `./mvnw spotless:apply` to fix formatting. If you change the API on purpose, copy `target/openapi.json` to `docs/openapi.json`.

[`ci.yml`](.github/workflows/ci.yml) runs on every pull request and every push to `main`:

To check an image yourself:

```text
gh attestation verify oci://ghcr.io/rume7/noventa:main --owner Rume7
cosign verify ghcr.io/rume7/noventa:main \
  --certificate-identity https://github.com/Rume7/noventa/.github/workflows/ci.yml@refs/heads/main \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com
```

See [ADR 0007](docs/adr/0007-ci-supply-chain-pipeline.md).
