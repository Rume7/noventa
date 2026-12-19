# 0006. Serve Swagger UI and the OpenAPI spec only with the `local` profile

- Status: Accepted
- Date: 2026-12-19

## Context

Developers want to send events from a browser while working on the server, without writing curl commands. Swagger UI does this from an OpenAPI spec.

The service is built around a strict, minimal HTTP surface ([ADR 0004](0004-strict-http-contract.md)): one endpoint, and `404` or `405` for everything else. A public Swagger UI would widen that surface, advertise the endpoint, and serve static files from a service that otherwise serves none.

`EventController` reads the raw request body instead of binding a Java type, so springdoc cannot infer a request schema on its own.

## Decision

- Add `springdoc-openapi-starter-webmvc-ui` (3.x, for Spring Boot 4).
- Disable API docs and Swagger UI in `application.yaml`. Enable both only in `application-local.yaml`, the `local` profile.
- `ContractFilter` passes `GET` on `/swagger-ui.html`, `/swagger-ui/**`, `/v3/api-docs`, and `/v3/api-docs/**` to Spring MVC only when `springdoc.api-docs.enabled` is true. Every other contract rule is unchanged.
- Describe the request body with a documentation-only `EventRequest` record and OpenAPI annotations on `EventController`, including a `view` and a `click_out` example. The controller still reads the raw body; runtime behaviour does not change.
- Keep OpenAPI annotations in `adapter.web`. `domain` and `application` do not depend on springdoc or swagger.
- The IntelliJ run configuration starts with the `local` profile. Docker and a plain `java -jar` do not.

## Consequences

- Developers can open `http://127.0.0.1:4173/swagger-ui.html` and send real requests with **Try it out**.
- The default and container builds keep the exact contract of ADR 0004. `EventServerTest` checks that the docs paths answer `404` by default; `ApiDocsServerTest` checks them with the profile on.
- The jar is larger, because springdoc and the Swagger UI assets are always packaged, even when disabled.
- `EventRequest` can drift from `EventValidator`. The validator is the source of truth; update both when a field or rule changes.
- Events sent from Swagger UI are stored like any other. Use a scratch `EVENTS_DB` when testing.
- Reversal: remove the dependency, `EventRequest`, `ApiDocsConfig`, the annotations, the filter exception, and `application-local.yaml`.
