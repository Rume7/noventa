# 0008. Require Keycloak-issued JWTs and authorize by realm role

- Status: Accepted
- Date: 2026-12-20

## Context

`POST /api/events` was public and unauthenticated ([ADR 0004](0004-strict-http-contract.md)). Anyone who found the URL could fill the log with well-formed but fake events, and there was no way to give analysts or operators a read endpoint without exposing it to everyone.

Four kinds of caller need access: signed-in users of the client app, the client app's backend (BFF) posting events for anonymous visitors, internal services, and operators who need aggregate numbers. The privacy driver still holds: the service must not store who a caller is.

## Decision

- Run as an OAuth2 resource server (`spring-boot-starter-security-oauth2-resource-server`). Every request to the API needs `Authorization: Bearer <JWT>`. The token must be signed by a key from the issuer's JWK set, carry the configured issuer, include `noventa-api` in `aud`, and be within its validity window.
- Keycloak is the identity provider. A realm export (`keycloak/noventa-realm.json`) and `compose.yaml` start it locally. Other environments set `NOVENTA_JWT_ISSUER_URI`, `NOVENTA_JWT_JWK_SET_URI`, and `NOVENTA_JWT_AUDIENCE`.
- Authorize by realm role, read from `realm_access.roles`. Only three roles are mapped; every other role is ignored.

  | Role | May call |
  |---|---|
  | `event-writer` | `POST /api/events` |
  | `analyst`, `admin` | `GET /api/events/stats` |

- Anonymous visitors never hold a token. The BFF uses the client-credentials grant with the `event-writer` role and posts on their behalf. Signed-in users and internal services get `event-writer` through their own client.
- Add `GET /api/events/stats`: totals by action, party, energy, and trigger. It returns no rows and no ids, so operators get numbers without a query API on the write path.
- Store nothing about the caller. The token's subject, client, and claims are used for the access decision and then dropped; the events table does not change.
- Keep the contract shape. `ContractFilter` still runs first, so unknown paths and methods answer `404` or `405` without a token. Security failures answer `401 unauthorized` (with `WWW-Authenticate: Bearer`, plus `error="invalid_token"` for a bad token) or `403 forbidden` (`error="insufficient_scope"`), as `text/plain` with `Cache-Control: no-store`, after the request body is drained.
- Stateless: no session, no cookies, so CSRF protection is off.
- Swagger UI (local profile only) declares a `bearer-jwt` scheme; developers paste a token from the local realm.
- Tests sign their own tokens and serve a JWK set from an in-process HTTP server, so `./mvnw verify` does not need Keycloak. CI starts Keycloak for `HttpCheck` against the packaged jar.

## Consequences

- Fake events need a stolen client secret or token instead of just the URL. Rate limiting is still the proxy's job.
- The service now depends on the issuer's JWK set at runtime. Keys are cached, but a cold start or key rotation needs the issuer reachable.
- The BFF's client secret is now a production secret. The secrets in the realm export are for local development only.
- Every client must obtain and refresh tokens. The client app needs a BFF, or the PKCE flow for signed-in users.
- Roles are coarse. Finer rules (per place, per tenant) would need scopes or claims and a new decision.
- ADR 0004's premise of a public endpoint no longer holds; its contract rules still apply.
- Reversal: remove the starter, `SecurityConfig`, `KeycloakRoleConverter`, `AuthErrors`, the JWT settings, and the OpenAPI security scheme. The stats endpoint can stay only behind another access control.
