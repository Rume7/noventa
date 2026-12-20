# Noventa

Noventa is the event backend for the Noventa client app. It accepts `POST /api/events`, validates each event strictly, and appends it to a SQLite log for offline analysis. Operators read aggregate counts from `GET /api/events/stats`. Every request needs a JWT from Keycloak, and access is decided by realm role. It is a Spring Boot 4.1.4 service on Java 25.

## Documentation

| Document | What it covers |
|---|---|
| [Architecture](docs/architecture.md) | Purpose, drivers, building blocks, runtime flow, data model, deployment, risks, and the evolution plan |
| [HTTP API](docs/api.md) | Authentication, fields, validation rules, status codes, and examples for both endpoints |
| [Decision records](docs/adr/README.md) | Why hexagonal, SQLite, Spring Boot 4 on Java 25, the strict HTTP contract, the Maven 3.9 pin, local-only Swagger UI, the CI pipeline, and JWT auth with Keycloak roles |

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

Set all three `NOVENTA_JWT_*` variables outside local development. `.env` holds local values and is gitignored. The service itself holds no secret: it only needs the issuer's public keys.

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
docker run --rm -p 4173:4173 -v noventa-data:/app/data \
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
