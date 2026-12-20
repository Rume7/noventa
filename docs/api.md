# Noventa HTTP API

The backend exposes two endpoints, both behind a bearer token. Everything else answers with a fixed status and a short plain-text body. The integration tests in `EventServerIT` enforce this contract, and `ApiDocsServerIT` checks the generated OpenAPI spec against [`openapi.json`](openapi.json).

Base URL: `http://<host>:4173` (port from `PORT`).

## Authentication

Send `Authorization: Bearer <access token>` with every request. The token is a JWT from the Keycloak `noventa` realm, and it is accepted only if:

- it is signed by a key from the realm's JWK set,
- `iss` is the configured issuer and `aud` includes `noventa-api`,
- it has not expired.

Access is decided by realm role, from `realm_access.roles`:

| Role | Endpoint | Typical holder |
|---|---|---|
| `event-writer` | `POST /api/events` | The client app's backend (client credentials, for anonymous visitors), signed-in users, internal services |
| `analyst` or `admin` | `GET /api/events/stats` | Operators |

The server stores nothing from the token. See [ADR 0008](adr/0008-jwt-auth-with-keycloak-roles.md).

| Status | Body | Header | When |
|---|---|---|---|
| `401` | `unauthorized` | `WWW-Authenticate: Bearer` | No token. |
| `401` | `unauthorized` | `WWW-Authenticate: Bearer error="invalid_token", …` | Malformed, badly signed, expired, wrong issuer, or wrong audience. |
| `403` | `forbidden` | `WWW-Authenticate: Bearer error="insufficient_scope", …` | Valid token without the role the endpoint needs. |

The token is checked before the body is read, so a request without a valid token gets `401` whatever its body. Requests to unknown paths or with unsupported methods still get `404` or `405` without a token (see [Every other request](#every-other-request)).

### Getting a token locally

`docker compose up --wait keycloak` starts Keycloak on <http://localhost:8080> with the realm from `keycloak/noventa-realm.json`. The credentials in that file are for local development only.

```text
# Client app backend (event-writer), client credentials:
curl -s -d grant_type=client_credentials -d client_id=noventa-bff -d client_secret=noventa-bff-dev-secret \
  http://localhost:8080/realms/noventa/protocol/openid-connect/token | jq -r .access_token

# A dev user (visitor = event-writer, analyst, admin), password grant on the noventa-dev client:
curl -s -d grant_type=password -d client_id=noventa-dev -d username=analyst -d password=analyst \
  http://localhost:8080/realms/noventa/protocol/openid-connect/token | jq -r .access_token
```

Tokens last five minutes.

## `POST /api/events`

Record one event. The server validates the body, adds a UTC timestamp, and appends one row to the event log.

### Request

- Body: one JSON object, UTF-8, at most **2048 bytes**.
- `Content-Length` is required. Requests sent with `Transfer-Encoding` (chunked) are refused with `413`.
- The `Content-Type` header is not checked; send `application/json`.
- Requires a token with the `event-writer` role.

### Fields

| Field | Required | Type | Rule |
|---|---|---|---|
| `session_id` | yes | string | 8–64 characters of `[a-zA-Z0-9_-]` |
| `party` | yes | string | `solo`, `couple`, or `family` |
| `energy` | yes | string | `high`, `steady`, or `done` |
| `trigger` | yes | string | `ask`, `heat`, `rain`, or `nearby` |
| `place_id` | yes | string | `[a-z0-9_]+` |
| `alternative_id` | yes, may be `null` | string or null | `[a-z0-9_]+` |
| `action` | yes | string | `view` or `click_out` |
| `click_id` | depends on `action` | string or null | 8–64 characters of `[a-zA-Z0-9_-]` |

Rules across fields:

- `click_out` requires a non-null `alternative_id` and a `click_id`.
- `view` must not send a non-null `click_id`. Omitting it or sending `null` is fine.
- Any key not in the table is rejected. The server never stores fields it does not know.
- Checks run in a fixed order, and only the first failure is reported: unknown keys, `session_id`, `party`, `energy`, `trigger`, `place_id`, `action`, `alternative_id`, then `click_id`.

### Examples

A suggestion was shown:

```http
POST /api/events HTTP/1.1
Authorization: Bearer eyJhbGciOiJSUzI1NiIs…
Content-Type: application/json

{"session_id":"session-1234","party":"family","energy":"done","trigger":"ask","place_id":"place_a","alternative_id":null,"action":"view"}
```

```http
HTTP/1.1 204 No Content
```

The visitor followed the suggestion:

```json
{"session_id":"session-1234","party":"family","energy":"done","trigger":"heat","place_id":"place_a","alternative_id":"card_a","action":"click_out","click_id":"click-1234"}
```

With curl:

```text
curl -i -X POST http://127.0.0.1:4173/api/events \
  -H "authorization: Bearer $TOKEN" \
  -H 'content-type: application/json' \
  -d '{"session_id":"session-1234","party":"solo","energy":"high","trigger":"rain","place_id":"museo_prado","alternative_id":null,"action":"view"}'
```

### Responses

Every non-204 response is `text/plain; charset=utf-8` with `Cache-Control: no-store`. The body is one of the fixed messages below, and never echoes the input.

| Status | Body | When |
|---|---|---|
| `204` | empty | The event was stored. |
| `400` | `invalid json` | Not valid UTF-8, not valid JSON, trailing data, or a bad `Content-Length`. |
| `400` | `body must be an object` | Valid JSON, but not an object. |
| `400` | `unexpected fields: <keys>` | One or more unknown keys, listed comma-separated. |
| `400` | `<field> is invalid` | A field is missing or breaks its rule, for example `party is invalid`. |
| `400` | `click_out requires alternative_id` | `click_out` with a null `alternative_id`. |
| `400` | `click_out requires click_id` | `click_out` without a `click_id`. |
| `400` | `view must not send click_id` | `view` with a non-null `click_id`. |
| `401` | `unauthorized` | No token, or an invalid one. See [Authentication](#authentication). |
| `403` | `forbidden` | The token lacks the `event-writer` role. |
| `413` | `body too large` | `Content-Length` over 2048, or a chunked body. |
| `500` | `could not record` | The database write failed. The server keeps running. |
| `500` | `server error` | Any other unexpected failure. |

Retrying is safe only after a `500`, or after a `401` with a fresh token. The endpoint is not idempotent: sending the same body twice stores two rows.

## `GET /api/events/stats`

Aggregate counts over the whole log, for operators. Requires a token with the `analyst` or `admin` role. It never returns rows, session ids, click ids, or place ids.

```text
curl -s http://127.0.0.1:4173/api/events/stats -H "authorization: Bearer $TOKEN"
```

```json
{"total":2,"by_action":{"click_out":1,"view":1},"by_party":{"family":2},"by_energy":{"done":2},"by_trigger":{"ask":2}}
```

| Status | Body | When |
|---|---|---|
| `200` | JSON as above, `Cache-Control: no-store` | Counts as of this request. Map keys are sorted; values that never occurred are absent. |
| `401` | `unauthorized` | No token, or an invalid one. |
| `403` | `forbidden` | The token has neither `analyst` nor `admin`. |
| `500` | `could not read` | The database read failed. |
| `500` | `server error` | Any other unexpected failure. |

## Every other request

| Request | Status | Body |
|---|---|---|
| `GET`, `PUT`, `DELETE`, or any non-POST method on `/api/events` | `405` | `method not allowed` |
| Any non-GET method on `/api/events/stats` | `405` | `method not allowed` |
| Any non-GET method on any other path | `405` | `method not allowed` |
| `GET` on any other path | `404` | `not found` |

With the `local` profile, `GET` on the Swagger UI and OpenAPI paths is also served; see [Try it in Swagger UI](#try-it-in-swagger-ui).

The server reads and discards the request body before answering (up to 64 KB; larger bodies close the stream), so the connection stays usable.

## Checking a running server

`com.noventa.HttpCheck` runs the contract against a live server and exits non-zero on the first mismatch. `NOVENTA_TOKEN` must hold a token with `event-writer` and neither `analyst` nor `admin`, such as the `noventa-bff` token above:

```text
NOVENTA_TOKEN=<token> java -cp target/classes com.noventa.HttpCheck http://127.0.0.1:4173
```

## Try it in Swagger UI

Swagger UI and the OpenAPI spec are disabled by default, including in Docker. With the `local` profile active, the server also answers these `GET` paths:

| Path | What it serves |
|---|---|
| `/swagger-ui.html` | Redirects to `/swagger-ui/index.html` |
| `/swagger-ui/**` | Swagger UI page and assets |
| `/v3/api-docs` | OpenAPI 3.1 spec as JSON |
| `/v3/api-docs/**` | Swagger UI configuration |

Without the profile, those paths answer `404 not found` like any other `GET`.

```text
java -jar target/noventa.jar --spring.profiles.active=local
SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run
```

Get a token as in [Getting a token locally](#getting-a-token-locally), open <http://127.0.0.1:4173/swagger-ui.html>, select **Authorize**, and paste it (without `Bearer `). Then expand `POST /api/events`, choose the `view` or `click_out` example, then **Try it out** and **Execute**. The request goes to the same endpoint and is stored like any other event, so point `EVENTS_DB` at a scratch file if you do not want test rows in your log. The spec documents the fields, patterns, and allowed values above; the server-side validator remains the source of truth.
