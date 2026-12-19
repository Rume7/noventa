# 0004. Own the HTTP contract instead of using framework defaults

- Status: Accepted
- Date: 2026-12-19

## Context

The endpoint is public and unauthenticated. The client and the existing integration tests depend on exact behaviour:

- exact status codes (204, 400, 405, 404, 413, 500)
- short plain-text error bodies
- a hard 2 KB body cap
- unknown JSON keys rejected

Spring's defaults differ from this:

- Jackson ignores or maps unknown keys, depending on configuration.
- Error responses are JSON documents or whitelabel pages, and they can echo request details.
- A wrong method can produce a 404 or 405 response with framework-specific bodies.
- Spring does not enforce a body cap of its own.

## Decision

- `ContractFilter` runs first and answers every request except `POST /api/events` itself: `405` or `404`, with a fixed body. It drains the request body, up to 64 KB, before answering.
- `EventController` reads the raw body:
  - it refuses chunked bodies and bodies over 2048 bytes with `413`
  - it decodes strict UTF-8
  - it parses with a small, strict JSON parser (`Json`) that rejects trailing data
- `EventValidator` operates on the parsed map, so unknown keys can be reported by name.
- `HttpResponses` writes every error as `text/plain; charset=utf-8` with `Cache-Control: no-store`. `ServerErrorAdvice` maps unexpected exceptions to `500 server error`.
- Whitelabel error pages and static resource mappings are disabled in `application.yaml`.

## Consequences

- The contract is explicit, fully tested (`EventServerTest`), and does not change when the framework does.
- Two pieces of plumbing that are normally free are now owned code: body handling and JSON parsing. The parser is about 240 lines, and its input is bounded by the 2 KB cap.
- Parser behaviour to know: duplicate keys keep the last value, and numbers are parsed but never valid for any field.
- New endpoints, such as Actuator, must be allowed in `ContractFilter` explicitly. This is intentional, but easy to forget.
- Reversal: if the API grows beyond a few fields, switch to Jackson with `FAIL_ON_UNKNOWN_PROPERTIES`, a size limit at the connector, and a `@ControllerAdvice` that keeps the same response bodies. The existing tests then guard the switch.
