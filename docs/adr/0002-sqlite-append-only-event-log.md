# 0002. SQLite as an append-only event log

- Status: Accepted
- Date: 2026-12-19

## Context

The backend appends small, independent rows and never reads them over HTTP. Analysis happens offline. Expected volume is low: one event per suggestion shown or followed. The service should run as a single small container with no managed dependencies to pay for or operate.

Options considered:

| Option | For | Against |
|---|---|---|
| SQLite file | Zero operations, transactional, easy to copy and query offline | One writer, one host, no network access |
| Postgres | Concurrent writers, scales out, standard tooling | A server to run, secure, back up, and pay for |
| Log file or object store | Simplest writes | No constraints or transactions; querying needs extra tooling |
| Analytics SaaS | Dashboards included | Sends visitor data to a third party; ties the schema to a vendor |

## Decision

Store events in one SQLite table on a persistent volume, through `JdbcTemplate` and `sqlite-jdbc`. Rows are insert-only; the application never updates or deletes them. Writes are serialised in `SqliteEventStore` to match SQLite's single-writer model. The server sets the timestamp, in UTC.

## Consequences

- Nothing to run besides the app. A backup is a file copy, and analysts can open the file directly.
- **Exactly one instance may run.** Two containers writing to the same file over a network volume risks corruption. This caps throughput at what one process can write serially.
- Losing the volume loses the data. Back it up on a schedule.
- There are no migrations yet (`create table if not exists`). The first schema change must add Flyway.
- Exit path: when a second instance or remote readers are needed, add a `PostgresEventStore` behind the existing `EventStore` port (see ADR 0001), and move the existing rows with a one-off copy. The domain, use case, and HTTP contract do not change.
