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
