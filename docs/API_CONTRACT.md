# REST API contract

## Implemented routes and response conventions

- `GET /actuator/health` reports aggregate health. The response contains a status and may advertise health group names. Actuator health responses use Spring Boot’s format rather than the business API envelope.
- `GET /actuator/health/liveness` reflects process availability. `GET /actuator/health/readiness` also uses both PostgreSQL runtime pools to check access to `app.users` and the approved `analytics.orders` view. A failed readiness check returns HTTP 503 and `{"status":"DOWN"}`. Public health responses omit database details and component status. Redis is monitored by Compose in this phase.
- `GET /v3/api-docs` serves generated OpenAPI JSON and `/swagger-ui.html` opens Swagger UI. Documentation includes the implemented health routes and the reusable `ApiError` schema. Its server URL uses the configured application context path on the same origin. The default local `dev` profile enables documentation. Other profiles default to disabled. Override with `API_DOCS_ENABLED`.
- The API returns `X-Correlation-ID`. Clients may supply a UUID in the same header. A valid UUID is normalized to lowercase. When the header is absent or invalid, the server generates one. The error body uses the same value in `traceId`.
- CORS covers `/api/**` and uses exact origins from the comma-separated `API_CORS_ALLOWED_ORIGINS`. Development defaults allow the local Vite origins on port 5173. Other profiles default to an empty allowlist. `API_CORS_ALLOW_CREDENTIALS` defaults to false. Allowed browser origins can read `X-Correlation-ID`. An origin denied by CORS receives no allow-origin header.

## Authentication API

All routes below use `/api/v1/auth`. JSON credentials have the shape `{"email":"person@example.invalid","password":"..."}`. Use a valid email of at most 254 characters. Registration requires at least 12 characters and at most 72 UTF-8 bytes for bcrypt. The service normalizes email case and rejects duplicates with `ACCOUNT_EXISTS` (409).

| Method | Route | Result |
|---|---|---|
| GET | `/csrf` | 200 with `{"token":"..."}` and a cookie containing the expected CSRF token |
| POST | `/register` | 201 with `{id,email}` |
| POST | `/login` | 200 with `{accessToken,expiresIn,user:{id,email}}` and a refresh cookie |
| POST | `/refresh` | 200 with a new access token and rotated refresh cookie |
| POST | `/logout` | 204, revokes the cookie’s refresh family when found and clears the cookie |
| GET | `/me` | 200 with `{id,email}` for the enabled bearer-token subject |

1. Fetch `/csrf` with credentials and send its masked token in `X-XSRF-TOKEN` on every auth POST. The server compares it with the cookie through Spring Security. A missing or invalid header or cookie returns `CSRF_INVALID` (403). Same-origin deployment is the default. Credentialed direct browser calls need an explicit CORS allowlist and credential opt-in. Cookies use `SameSite=Strict`, so direct browser calls also need a same-site deployment.
2. After login send the access JWT in `Authorization: Bearer <token>`. `expiresIn` is in seconds (default 300). Unauthenticated protected requests return `UNAUTHENTICATED` and a bearer challenge. Login failures for unknown users, wrong passwords, and disabled accounts use `INVALID_CREDENTIALS`.
3. Refresh uses the opaque cookie. It replaces the old token atomically and keeps the family’s original expiration (default seven days). Reuse of a rotated token revokes the family. Rejected refreshes return 401 and clear the cookie. Logout uses the cookie and CSRF header, even if the access JWT is expired. A previously issued access JWT can remain valid until its short expiry.
4. Cookie writes are host-only, `HttpOnly`, `SameSite=Strict`, and scoped to `/api/v1/auth` under the configured servlet context. Secure cookies are required in production. The local development profile defaults to HTTP-compatible cookies. Authentication responses are marked `no-store`. Password and refresh-token hashes stay in PostgreSQL.
5. A login address can attempt up to eight requests per one-minute window by default. The atomic counter is shared through PostgreSQL. A blocked request returns `RATE_LIMIT_EXCEEDED` (429) and `Retry-After` in seconds. The source is the servlet remote address. Behind a proxy it represents the proxy unless trusted forwarding is configured.

The frontend keeps access tokens in memory and tries the refresh cookie when entering auth pages after a reload. A protected Axios request that returns 401 can be retried once while its original session remains active. A session change cancels a queued retry before dispatch. Concurrent 401s share one refresh per tab. Concurrent refreshes from separate tabs can trigger the server’s reuse defense and require sign-in again.

### Testing authentication in Postman

Import `http://127.0.0.1:8080/v3/api-docs` in Postman and generate a collection. If the import generates a relative server URL, set the collection's base URL to `http://127.0.0.1:8080`. Use the same hostname for every request so Postman can retain the cookies in its cookie jar.

1. Send **Get a CSRF token**. Copy the JSON `token` into the `X-XSRF-TOKEN` header for register, login, refresh, and logout.
2. Register with a valid test email and a password of at least 12 characters, then sign in with the same credentials. Postman stores the refresh cookie from the login response.
3. For **Get the signed-in user**, select Bearer Token and paste the login response's `accessToken`.
4. Send **Refresh the session** with the CSRF header and cookie jar enabled. Use the new access token for subsequent requests. Send **Sign out** with the CSRF header to clear the refresh session.

The OpenAPI document is also available through Swagger UI at `http://127.0.0.1:8080/swagger-ui.html`. A working authentication flow requires the application schema in Neon.

## Planned business API

Business routes use `/api/v1` and JSON UTF-8. Success payloads are route-specific. UUIDs are strings, timestamps use ISO-8601 UTC, and decimal result values use strings to preserve precision. These routes will use the implemented bearer authentication boundary. Private resources require ownership (404 for non-owned resources). Pagination defaults to page 0, size 20, maximum 100, with stable sorting by creation time and ID.

| Method | Path | Result |
|---|---|---|
| POST | /conversations | 201 id,title,version,status |
| GET | /conversations | paginated list; optional search |
| GET | /conversations/{id} | metadata/current state |
| PATCH | /conversations/{id} | rename with expectedVersion |
| DELETE | /conversations/{id} | 204 soft delete; reject active turn |
| POST | /conversations/{id}/messages | query or clarification |
| GET | /conversations/{id}/messages | paginated durable messages |
| GET | /queries | owned history with search/status/date filters |
| GET | /queries/{id} | result snapshot and metadata |
| GET | /queries/{id}/export | authorized text/csv attachment |
| GET | /schema/tables | approved objects |
| GET | /schema/tables/{name} | approved columns/relationships |
| GET | /schema/metrics | metric definitions |
| GET | /schema/dimensions | dimensions |

Conversation create optional title; server defaults title. PATCH body title,expectedVersion.

## Message request (one of three variants)
```json
{"message":"Show top 5 products","clientMessageId":"<uuid>","expectedVersion":0}
```
```json
{"clarificationId":"<uuid>","selectedOptionId":"PRODUCT_REVENUE","clientMessageId":"<uuid>","expectedVersion":1}
```
```json
{"clarificationId":"<uuid>","message":"By revenue please","clientMessageId":"<uuid>","expectedVersion":1}
```
Reject ambiguous payload shapes. Version advances once per accepted turn; internal processing state changes use separate lease/CAS mechanism. Idempotency lookup precedes version check for exact replay. In-flight duplicate returns 409 PROCESSING with retry guidance; terminal replay returns stored outcome.

## Response variants (HTTP 200)
```json
{"status":"NEEDS_CLARIFICATION","conversationId":"<uuid>","messageId":"<uuid>","version":1,"clarification":{"id":"<uuid>","type":"METRIC","question":"Rank by which metric?","options":[{"id":"PRODUCT_REVENUE","label":"Revenue"},{"id":"UNITS_SOLD","label":"Units sold"}]}}
```
```json
{"status":"COMPLETED","conversationId":"<uuid>","messageId":"<uuid>","queryId":"<uuid>","version":2,"sql":"SELECT ...","result":{"columns":[{"name":"product_name","type":"STRING"},{"name":"revenue","type":"DECIMAL"}],"rows":[["Laptop","95000.00"]],"rowCount":1,"truncated":false},"assumptions":["Completed orders only","All time"],"metrics":{"executionTimeMs":120,"totalProcessingTimeMs":2100,"llmCalls":2},"suggestedChart":{"type":"BAR","xColumn":"product_name","yColumn":"revenue"}}
```
```json
{"status":"UNSUPPORTED_QUERY","conversationId":"<uuid>","messageId":"<uuid>","version":3,"message":"Employee salaries are outside the supported analytics domain."}
```
Examples are illustrative. Columns unique; row arrays follow column order; types STRING, DECIMAL, INTEGER, BOOLEAN, DATE, TIMESTAMP; large integers may be strings; null preserved. Chart suggestion nullable. Messages store response variant, not rerun on reload. No raw SQL submission endpoint.

## Error contract

Application errors use `application/json` and an HTTP status matching the numeric `status` field. Clients should branch on the stable `code`; `message` is safe display text. `fieldErrors` is always an array and holds safe field names and messages where validation can identify a field. Parameter errors use the name declared in the HTTP binding, when present. Request bodies, rejected values, internal exception messages, credentials and stack traces are omitted.

```json
{
  "status": 400,
  "code": "INVALID_REQUEST",
  "message": "The request is invalid.",
  "traceId": "62fb369b-a52a-4d28-a553-f1bf78369a11",
  "fieldErrors": [{"field":"limit","message":"Invalid value."}]
}
```

Malformed JSON and invalid parameter types also use `INVALID_REQUEST`. They can have an empty `fieldErrors` array. CORS failures use `CORS_DENIED`; browsers enforce CORS and prevent a denied origin from reading the response.

| HTTP status | Error code | Meaning |
|---|---|---|
| 400 | `INVALID_REQUEST` | Input validation, parsing or binding failed |
| 401 | `UNAUTHENTICATED`, `INVALID_CREDENTIALS` | Authentication required or credentials rejected |
| 403 | `ACCESS_DENIED`, `CORS_DENIED`, `CSRF_INVALID`, `SQL_POLICY_VIOLATION` | Authorization, origin or SQL policy rejected the request |
| 404 | `NOT_FOUND` | Route or resource unavailable |
| 405 | `METHOD_NOT_ALLOWED` | Method unsupported. The response includes `Allow` when known. |
| 406 | `NOT_ACCEPTABLE` | Response format unsupported |
| 409 | `ACCOUNT_EXISTS`, `SESSION_VERSION_CONFLICT`, `PROCESSING`, `IDEMPOTENCY_CONFLICT` | Duplicate account, conversation state or request identifier conflict |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Request content type unsupported |
| 422 | `INVALID_INTENT` | Request syntax is valid but the query intent is invalid |
| 429 | `RATE_LIMIT_EXCEEDED`, `PROVIDER_RATE_LIMITED` | Application or upstream provider throttled the request |
| 500 | `INTERNAL_ERROR` | Unexpected application error |
| 503 | `LLM_UNAVAILABLE`, `DATABASE_EXECUTION_FAILED` | Provider unavailable or database operation failed |
| 504 | `QUERY_TIMEOUT` | Database query timed out |

Other framework 4xx responses use `HTTP_ERROR` and preserve their HTTP status. Domain codes are defined now for later route implementations. In the planned conversation flow, an accepted terminal turn failure persists its outcome and advances the version before the client refetches. CSV export uses stored snapshots and quoted, formula-safe fields.
