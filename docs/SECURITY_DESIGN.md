# Security design

Threats: prompt injection, hallucinated SQL, destructive statements, data exfiltration through functions/catalogs, resource exhaustion, IDOR, refresh token theft, XSS/CSRF, CSV injection, secret leakage. Model and frontend are untrusted.

## Defense in depth
- Authenticate, authorize ownership, validate payloads, rate limit and cap prompt length. Passwords adaptive hash (Argon2id or BCrypt with appropriate limits). Short-lived signed JWT; verify algorithm, issuer, audience, expiry; rotate hashed refresh tokens, revoke family on reuse. Cookie CSRF/origin controls, HTTPS in deployed environment. Do not expose tokens in logs/localStorage.
- Only approved structured intent can proceed. Use canonical SQL plan for supported operations and verify candidate SQL semantics (mandatory filters, grain, join paths). AST validation alone does not establish semantic correctness.
- JSqlParser: exactly one supported SELECT; inspect every AST node, resolve aliases, fully qualify allowed views/columns, allowlist functions/operators and joins; reject unknown nodes. Reject CTEs/subqueries/set operations/window functions initially unless explicitly implemented with complete validation; SELECT INTO, locking, system catalogs, SELECT *, unapproved functions, DML/DDL, cross joins and multiple statements. No regex-only validation.
- Bind all user-derived values with typed named parameters; never interpolate identifiers from user input. Trusted registry supplies allowed identifiers and constants. Validate placeholder set exactly; cap limits and result size. Use backend canonical limit and fetch at most 101 rows to detect truncation where appropriate.
- Analytics role: read-only transaction, restricted grants, no access to private base tables/app DB; audit PUBLIC grants and unsafe functions. Statement timeout 5s, lock timeout, max 5 connections, complexity cap and bounded concurrency. LIMIT does not bound work. Separate app/migration credentials. No arbitrary SQL execution API.
- Treat all output as untrusted text. React escapes text; sanitize any optional Markdown. CSV quote fields; neutralize leading =,+,-,@, tabs/control chars in untrusted text cells (including headers); preserve trusted numeric representation separately. Prevent unauthorized export. Redact logs, bounded retention and snapshot size.

## Verification
Test direct role connections, prohibited SQL through mocked provider, nested AST bypasses, aliases, invalid placeholders, unauthorized conversations/query IDs, replay/version conflicts, expired/rotated tokens, CSRF, XSS text rendering, formula injection, timeout and rate limit. Audit dependency vulnerabilities. No production-security guarantee; MVP uses synthetic data and limited SQL grammar. Public deployment requires TLS, secret management, abuse controls and review.

## Implemented authentication boundary

The Spring Security chain requires a bearer JWT for private API routes. HS256 signature, issuer, audience, subject shape and expiry are verified. Passwords use BCrypt with work factor 12 and a 72-byte limit. Refresh values contain 256 random bits and are stored as SHA-256 digests. Rotation and logout take the same PostgreSQL user-row lock so concurrent attempts cannot create two valid successors. The client receives the new cookie only after the transaction commits.

Cookie-changing auth requests need the masked Spring CSRF header and its corresponding HttpOnly cookie. Both cookies are host-only and SameSite=Strict. Secure is required in the production profile. CORS restricts configured browser origins independently of bearer authorization. Auth responses are non-cacheable, and application request logs omit bodies, cookies, headers and raw paths.

The fixed login window uses an atomic database counter per servlet remote address. Deployment behind a reverse proxy needs a trusted address policy. There is no distributed browser-tab coordination for refresh, and access JWTs issued before logout can remain valid until expiry. [Authentication API](API_CONTRACT.md#authentication-api)

## Implemented SQL AST validation boundary (Phase 11)

`SqlValidationService` parses every `GeneratedQuery` via JSqlParser 5.4 (`CCJSqlParserUtil.parseStatements`) using a fail-closed AST policy and is the sole producer of `ValidatedQuery`:

- **Supported SQL subset**: Exactly one read-only `PlainSelect` referencing approved `analytics.*` views (`orders`, `order_items`, `customers`, `products`, `categories`) within the `QueryIntent`'s grain-safe `allowedTables` set; `INNER` / `LEFT` joins with a single `ON` expression; explicit column projections with safe `[a-z][a-z0-9_]*` aliases; allowlisted functions (`SUM`, `COUNT`, `AVG`, `MIN`, `MAX`, `DATE_TRUNC` with `'day'|'week'|'month'|'year'`, `COALESCE`); `AT TIME ZONE` matching the configured business timezone; `CASE WHEN ... END`; `WHERE` / `HAVING` / `GROUP BY` / `ORDER BY`; and bounded `LIMIT :limit` (required for row-returning operations, `1..maxResults`).
- **Rejected fail-closed**: Multi-statement batches, DML/DDL, CTEs (`WITH`), subqueries, set operations (`UNION`/`INTERSECT`/`EXCEPT`), `SELECT INTO`, locking clauses (`FOR UPDATE`), `SELECT *` / `t.*`, `CROSS`/`NATURAL`/comma joins, positional `?` parameters, raw literals inside filter predicates, schema-qualified or unapproved functions, unapproved schemas/tables/columns, and any unrecognized AST node.
- **Database defense-in-depth**: `querysense_analytics_reader` runs with `NOINHERIT`, `default_transaction_read_only = on`, `statement_timeout = '5s'`, `lock_timeout = '1s'`, `REVOKE EXECUTE` on `lo_creat*` / `lo_from_bytea`, and `analyticsJdbcTemplate` enforces a 5s JDBC `queryTimeout` and `maxRows = 101`.
- **Remaining limitations**: CTEs, subqueries, window functions, and set operations are rejected in this phase; JSqlParser is paired with PostgreSQL role/grant/timeout enforcement rather than treated as a standalone security boundary.

## Phase 14 Security & Observability Controls
- **Query History Ownership & Parameterization**: `GET /api/v1/queries` joins `app.query_history` with `app.conversations` filtering strictly by `c.user_id = ? AND c.deleted_at IS NULL`, with escaped `ILIKE` search patterns and bound JDBC parameters.
- **Actuator Protection**: `/actuator/health` and `/actuator/health/**` remain public for liveness/readiness probes (with `show-details: never`), while `/actuator/metrics/**`, `/actuator/info`, and `/actuator/prometheus/**` require JWT authentication.
- **Safe Audit & Retention**: `AuditService` records `action`, `outcome`, `resourceId`, and `traceId` without credentials, SQL literals, or query result rows. `RetentionService` enforces configurable retention windows for result snapshots, query history, and audit records.
