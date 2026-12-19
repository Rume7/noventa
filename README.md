# Noventa

Noventa is a Spring Boot 4.1.4 event server on Java 25. It accepts `POST /api/events` and writes one validated row to a local SQLite file. There is no read API, no account, and no payment.

## Layout

The code follows a small hexagonal layout:

- `noventa.domain.event` — `Event` and validation. No Spring, JDBC, or servlet types.
- `noventa.application` — `RecordEventService` plus one inbound port (`RecordEvent`) and one outbound port (`EventStore`).
- `noventa.adapter.web` — HTTP contract, JSON parsing, and request mapping.
- `noventa.adapter.persistence` — SQLite store that implements `EventStore`.
- `noventa.config` — Spring wiring for the database, store, and use case.

## Contract

- Bind `0.0.0.0`
- Port `4173`, or `PORT` when that variable is set
- Database `data/events.sqlite`, or `EVENTS_DB` when that variable is set
- `POST /api/events` returns `204` when the row is stored
- Invalid JSON or a rejected event returns `400`
- A body over 2048 bytes returns `413`
- Any other method on `/api/events` returns `405`
- Unknown keys are rejected
- `session_id` is 8 to 64 characters of `[a-zA-Z0-9_-]`

## Run

Use Temurin 25. Then:

```text
./mvnw test
./mvnw -q -DskipTests package
java -jar target/noventa.jar
```

Copy `.env` for local `PORT` and `EVENTS_DB`. Git ignores that file.

## Docker

Build and run the backend image:

```text
docker build -t noventa .
docker run --rm -p 4173:4173 -v noventa-data:/app/data noventa
```

`PORT` and `EVENTS_DB` work the same as a local run. The image writes SQLite to `/app/data/events.sqlite` unless `EVENTS_DB` is set. Mount a volume on `/app/data` so the database survives container restarts.

## Quality gate

[`.github/workflows/ci.yml`](.github/workflows/ci.yml) runs the validator unit tests and the HTTP integration tests on every push to `main` and every pull request.
