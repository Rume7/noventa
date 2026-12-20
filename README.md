# Noventa

Noventa is the event backend for the Noventa client app. It accepts `POST /api/events`, validates each event strictly, and appends it to a SQLite log for offline analysis. It is a Spring Boot 4.1.4 service on Java 25.

There is no read API, no accounts, and no personal data.

## Documentation

| Document | What it covers |
|---|---|
| [Architecture](docs/architecture.md) | Purpose, drivers, building blocks, runtime flow, data model, deployment, risks, and the evolution plan |
| [HTTP API](docs/api.md) | Fields, validation rules, status codes, and examples for `POST /api/events` |
| [Decision records](docs/adr/README.md) | Why hexagonal, SQLite, Spring Boot 4 on Java 25, the strict HTTP contract, the Maven 3.9 pin, and local-only Swagger UI |

## Layout

```text
src/main/java/com/noventa
├── domain/event          Event and EventValidator (pure Java)
├── application           RecordEvent use case and the EventStore port
├── adapter/web           HTTP contract, body handling, JSON parsing, OpenAPI docs
├── adapter/persistence   SQLite implementation of EventStore
└── config                Spring wiring
```

Dependencies point inward: adapters depend on `application`, which depends on `domain`. See [ADR 0001](docs/adr/0001-thin-hexagonal-architecture.md).

## Run locally

Requires Temurin 25. The Maven wrapper downloads Maven 3.9.16.

```text
./mvnw verify
java -jar target/noventa.jar
```

| Variable | Default | Purpose |
|---|---|---|
| `PORT` | `4173` | HTTP port; the server binds `0.0.0.0` |
| `EVENTS_DB` | `data/events.sqlite` | SQLite file; parent folders are created |

`.env` holds local values for these variables and is gitignored. Nothing in this service needs a secret.

In IntelliJ, open the project as Maven, use JDK `temurin-25`, then run the `NoventaApplication` configuration. It starts with the `local` profile, so Swagger UI is available.

## Try it in Swagger UI

Swagger UI and the OpenAPI spec are off by default, including in Docker. Start the server with the `local` profile to turn them on:

```text
java -jar target/noventa.jar --spring.profiles.active=local
SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run
```

Open <http://127.0.0.1:4173/swagger-ui.html>, expand `POST /api/events`, pick the `view` or `click_out` example, then use **Try it out** and **Execute**. A stored event answers `204`. The spec is at `/v3/api-docs`. See [ADR 0006](docs/adr/0006-swagger-ui-local-only.md).

## Docker

```text
docker build -t noventa .
docker run --rm -p 4173:4173 -v noventa-data:/app/data noventa
```

Mount a volume on `/app/data`, or events are lost when the container is replaced. Run a single instance only: SQLite supports one writer.

The image runs as a non-root user (uid 10001) and uses Spring Boot's layered jar, so a code change rebuilds only the small application layer. Every commit on `main` is published, signed, as `ghcr.io/rume7/noventa:sha-<commit>`, and the newest one that passes every check is also tagged `ghcr.io/rume7/noventa:main`.

## Quality gate

`./mvnw verify` runs the same checks locally as CI: the google-java-format check, unit and ArchUnit tests (`*Test`), server tests (`*IT`), the OpenAPI contract diff against [`docs/openapi.json`](docs/openapi.json), and the JaCoCo coverage floor. Run `./mvnw spotless:apply` to fix formatting. If you change the API on purpose, copy `target/openapi.json` to `docs/openapi.json`.

[`ci.yml`](.github/workflows/ci.yml) runs on every pull request and every push to `main`:

| Stage | What runs |
|---|---|
| Checkout and policy | Branch name, pinned Maven checksum, actionlint |
| Build, lint and unit | Spotless, Surefire, ArchUnit |
| Dependency and license audit | Maven dependency graph submission; dependency review fails on new high or critical CVEs and licenses outside the allowlist |
| SAST and secrets | CodeQL (Java and workflows), Gitleaks |
| Integration and contract | Failsafe `*IT` tests, OpenAPI diff, coverage floor, `HttpCheck` against the packaged jar |
| Merge gate | Pull requests stop here |
| Package (main only) | Build and push the image as `sha-<commit>` |
| Scan, SBOM, sign (main only) | Trivy fails on critical vulnerabilities; CycloneDX SBOMs for the app and image; Cosign keyless signature and build provenance |
| Publish and promote (main only) | Verify the signature and attestations, then tag the same digest `main` |

To check an image yourself:

```text
gh attestation verify oci://ghcr.io/rume7/noventa:main --owner Rume7
cosign verify ghcr.io/rume7/noventa:main \
  --certificate-identity https://github.com/Rume7/noventa/.github/workflows/ci.yml@refs/heads/main \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com
```

See [ADR 0007](docs/adr/0007-ci-supply-chain-pipeline.md).
