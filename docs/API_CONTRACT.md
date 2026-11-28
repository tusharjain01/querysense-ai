# REST API contract

The current application exposes `GET /actuator/health` outside the versioned API. A healthy application responds with HTTP 200 and `{"status":"UP"}`. The business API below describes later phases.

Base `/api/v1`. JSON UTF-8; UUID strings; timestamps ISO-8601 UTC; decimal result values serialized as strings to preserve precision. Auth bearer JWT except registration/login/refresh. Refresh cookie HttpOnly, SameSite, Secure in HTTPS; validate CSRF/origin for cookie-authenticated endpoints. All private resources ownership-checked (404 for non-owned resources). Pagination page=0,size=20, max=100; stable sort by createdAt/id. OpenAPI is generated and checked against frontend types.

| Method | Path | Result |
|---|---|---|
| POST | /auth/register | 201 user profile |
| POST | /auth/login | 200 accessToken + expiresIn + user; refresh cookie |
| POST | /auth/refresh | 200 rotated accessToken and cookie |
| POST | /auth/logout | 204 revoke family and clear cookie |
| GET | /auth/me | 200 user profile |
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

Registration/login body email,password; enforce documented length/rate limits. Conversation create optional title; server defaults title. PATCH body title,expectedVersion.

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

## Errors
```json
{"status":409,"code":"SESSION_VERSION_CONFLICT","message":"Conversation changed; refresh and try again.","traceId":"abc123","fieldErrors":[]}
```
400 INVALID_REQUEST, 401 UNAUTHENTICATED, 403 ACCESS_DENIED/SQL_POLICY_VIOLATION, 404 NOT_FOUND, 409 SESSION_VERSION_CONFLICT/PROCESSING/IDEMPOTENCY_CONFLICT, 429 RATE_LIMIT_EXCEEDED, 503 LLM_UNAVAILABLE, 504 QUERY_TIMEOUT. On accepted turn failure persist terminal outcome and version; client refetches conversation before retry. Return sanitized messages, no stack traces. CSV uses snapshot, no rerun, safe formula handling and quoted fields.
