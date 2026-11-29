# Implementation progress

Updated after Phase 16 verification on 2026-11-29.

| Phase | Status | Verification evidence | Blockers |
|---|---|---|---|
| 1. Project initialization | VERIFIED | Backend and frontend builds, 13 automated tests, live HTTP smoke, PostgreSQL and Redis healthy | — |
| 2. Database and synthetic data | VERIFIED | Review rerun: 5 backend unit/smoke tests, 4 PostgreSQL integration tests. Original verification also covered frontend and isolated Compose | — |
| 3. Common backend infrastructure | VERIFIED | Clean backend build, 13 unit/HTTP/MockMvc tests and 5 PostgreSQL integration tests | — |
| 4. Authentication and authorization | VERIFIED | Review rerun: 25 backend tests, 18 frontend tests and clean builds. Initial verification also covered proxied live auth | — |
| 5. Provider-independent LLM integration | VERIFIED | 41 offline tests passed including loopback Gemini transport and PostgreSQL tests | Live Gemini opt-in skipped |
| 6. Schema and semantic layer | VERIFIED | Review rerun: 40 unit/HTTP tests and 11 PostgreSQL Testcontainers tests; Compose configuration valid | — |
| 7. Intent recognition | VERIFIED | Review rerun: 92 unit/HTTP tests and 12 PostgreSQL Testcontainers tests; 47 structured intent fixtures plus regression coverage | Live intent quality evaluation deferred |
| 8. Clarification engine | VERIFIED | Review rerun: 112 unit/HTTP tests and 13 PostgreSQL Testcontainers tests; detector, policy, and multi-turn coverage | Live free-text quality evaluation deferred |
| 9. Conversation management | VERIFIED | 117 unit/HTTP tests and 11 PostgreSQL + Redis Testcontainers integration tests in `ConversationManagementIT` | SQL generation/execution deferred to Phases 10–12 |
| 10. SQL generation | VERIFIED | 124 unit/HTTP tests (7 new tests in `SqlGenerationServiceTest`) and 25 Testcontainers integration tests | Independent AST validation (Phase 11) and execution (Phase 12) next |
| 11. SQL validation and security | VERIFIED | 157 unit/HTTP tests (33 new tests in `SqlValidationServiceTest`) and 26 Testcontainers integration tests (including `SqlSecurityIT`) | Execution and orchestration deferred to Phase 12 |
| 12. Execution and orchestration | VERIFIED | 161 unit/HTTP tests (4 new tests in `ExecutionAndOrchestrationTest`) and 27 Testcontainers integration tests (including `EndToEndOrchestrationIT`) | Frontend workspace deferred to Phase 13 |
| 13. Frontend workspace | VERIFIED | `format:check`, `lint`, `typecheck`, 23 Vitest tests, and `vite build` passed; Playwright spec `e2e/workspace.spec.ts` added | Live Playwright browser run requires running backend + Vite dev server |
| 14. History/schema/observability | VERIFIED | History, schema, audit, retention and frontend navigation covered in the Phase 15 run | — |
| 15. Testing and AI evaluation | VERIFIED (mock) | Review rerun: 173 unit/HTTP, 30 integration, 27 Vitest and 3 Playwright tests passed; mock benchmark executed 200 cases per arm | Live benchmark not measured |
| 16. Deployment and documentation | VERIFIED LOCALLY | 175 unit/HTTP, 30 integration, 27 Vitest, 3 Playwright scenarios; Docker builds and both image layouts passed smoke checks | Hosted deployment and GitHub Actions runner not exercised |

## Phase report template
Date / phase / changed files / decisions / commands and actual results / manual verification / known limitations / next phase (not started).

## Phase 1 report

- **Backend** — `backend/pom.xml`, the Maven wrapper and `backend/src/` provide one Java 21 Spring Boot 3.5.16 application. The `dev`, `test` and `prod` settings are in separate profile files. The default `dev` profile binds to loopback, smoke tests use a random loopback port, and `prod` selects structured console logs. Spring Boot Actuator owns the health route.
- **Frontend** — `frontend/src/app` composes React Router routes, `frontend/src/features/connectivity` owns the landing page and health client, and `frontend/src/components/ui` holds the local shadcn/ui button. `components.json`, strict TypeScript aliases, Tailwind’s Vite plugin, ESLint, and Prettier support the source layout. The health request travels through an exact Vite proxy route to Actuator.
- **Dependencies** — The npm registry peer ranges were checked before installation. Tailwind and its Vite plugin are both 4.3.5 and the plugin accepts Vite 8. React Router 7.18.7 accepts React 19. ESLint 10.16.0 and TypeScript ESLint 8.74.0 are compatible, with Node 22.13+ on the 22.x line. Prettier 3.10.1 is pinned. Resolved versions are recorded in the lockfile. [Tailwind Vite guide](https://tailwindcss.com/docs/installation/using-vite) · [shadcn/ui Vite guide](https://ui.shadcn.com/docs/installation/vite) · [React Router compatibility](https://reactrouter.com/changelog)
- **Infrastructure** — `compose.yaml` publishes PostgreSQL and Redis on loopback, with separate health checks and named volumes. Redis uses append-only persistence. `.env.example` leaves the PostgreSQL password blank and `.gitignore` excludes local environment files.
- **Verification** — `./mvnw clean verify` packaged the executable JAR and passed two HTTP tests covering aggregate health and disabled environment access. `npm ci`, `npm run format:check`, `npm run lint`, `npm run typecheck`, `npm test` and `npm run build` passed. The eleven frontend tests cover route rendering, the fallback route, health response handling, request setup failure and timeout cleanup. `npm audit` reported zero vulnerabilities.
- **Runtime smoke** — Compose configuration passed validation with a local password supplied and `docker compose up -d --wait` reported both services healthy. The packaged API returned `{"status":"UP"}` directly and via Vite. Vite served the landing HTML and returned HTTP 502 from the proxy after the API stopped.
- **Manual check** — Follow the [local setup guide](../README.md) to click the connection check with the API running and again after stopping it. Automated route rendering and HTTP smoke checks ran without an interactive browser.
- **Limitations** — Health measures the API process. Database wiring and fixtures, authentication and AI are deferred. Java emitted a Mockito dynamic-agent warning. npm showed a notice about an optional `fsevents` install script. Neither prevented verification.

### Phase 1 engineering review

- PostgreSQL readiness now requires an authenticated `SELECT 1` against the configured database over the Compose network. The image trusts internal loopback connections, so the probe uses the service hostname. Docker Compose validation and startup passed for both services. The equivalent probe succeeded with the configured password and failed with an invalid one.
- The connectivity client handles request setup and fetch failures in the same path, aborts a pending request at its deadline, and clears its timer on completion. Vitest covers these cases with fake timers and stubbed fetch, alongside route-rendering smoke tests.
- Re-ran the clean Maven and npm builds and both test suites. All 13 tests passed, frontend formatting, lint and type checks passed, and npm audit reported zero vulnerabilities. The live HTTP smoke returned `UP` directly and through Vite, 404 for `/actuator/env`, and 502 after the backend stopped.

## Phase 2 report

- **Bootstrap and schema** — `infra/postgres/bootstrap.sh`, `bootstrap.sql`, and `.env.example` provision the two databases and four logins in the existing Compose service. The two Flyway tracks define six app tables, seven analytics base tables, five approved views, constraints, indexes and explicit grants.
- **Spring wiring** — `DatabaseConfiguration` makes application JPA primary and binds a qualified JDBC template and transaction manager to the read-only analytics pool. `MigrationConfiguration` creates independent Flyway initializers with owner credentials. The `prod` profile defaults to migrations disabled.
- **Fixtures** — `SyntheticDataGenerator` executes the parameterized fixture settings and fixed generation script in one transaction. The `seed` profile exposes the small and demo presets. A seed run locks against competing seed runs and refuses an already populated database. Cross-table consistency is checked in integration tests. Base-table constraints enforce individual row and foreign-key rules.
- **Maven** — `./mvnw clean verify` with the Docker Desktop socket configuration passed 2 HTTP smoke tests and 3 Testcontainers integration tests against PostgreSQL 17.12, with zero failures, errors, or skips. The tests checked both migrations, runtime binding, app CRUD, analytics view reads, DML and private access denials, repeatability and financial consistency at both fixture sizes.
- **Frontend regression** — `npm run format:check`, `npm run lint`, `npm run typecheck`, `npm test` (11 passed) and `npm run build` passed.
- **Runtime smoke** — An isolated Compose project started healthy. Running the bootstrap twice succeeded. The seed CLI loaded 20 orders, the reader counted all 20 through the approved view, and the packaged API returned `UP` with only runtime database credentials under `prod`. The disposable Compose project was removed after verification.
- **Manual check** — Follow the [README](../README.md) for bootstrap, API startup, the seed command, and the read-only SQL check. The [database design](DATABASE_DESIGN.md) lists schema, roles, metrics and fixture options.
- **Limitations** — Cross-table financial rules are enforced by fixture construction and tests. There is no production analytics writer, application CRUD API, or LLM integration in this phase.

### Phase 2 engineering review

- Bootstrap now rejects reused logins with elevated attributes or role membership and rejects existing databases with unexpected owners. A PostgreSQL integration test verifies rejection of an analytics reader that was granted owner membership and successful bootstrap after correcting it.
- Runtime configuration validates separation from the configured migration username even with no migration password, and exposes validated per-pool acquisition timeouts. No dependency versions or Flyway migration checksums changed.
- Seeding explicitly uses READ COMMITTED after the advisory lock. The integration suite verifies rollback after a late fixture failure and exactly one commit from two concurrent seed calls.
- Re-ran `./mvnw clean verify` with the Docker Desktop socket overrides. Five unit/smoke tests and four PostgreSQL 17.12 integration tests passed with zero failures or skips. `sh -n infra/postgres/bootstrap.sh` passed.

## Phase 3 report

- **HTTP infrastructure** — `common/web` adds typed error codes, an immutable error envelope, centralized MVC advice and a sanitized servlet error fallback. Validation preserves safe field names and generic messages. The correlation filter emits structured request method, route template, status, duration and trace ID. It clears the logging context after each synchronous request.
- **Browser and documentation configuration** — An exact-origin CORS allowlist applies to `/api/**`. Springdoc 2.10.1 generates the implemented endpoints and the reusable error schema, with OpenAPI and Swagger UI enabled by default in development. [Springdoc compatibility](https://springdoc.org/v2/faq.html)
- **Health** — Aggregate and readiness health include lightweight queries against the migration-backed application table and analytics view using runtime credentials. Liveness stays independent of the database. Public details and components are hidden.
- **Verification** — `./mvnw clean verify` with the Docker Desktop socket configuration built the executable JAR and passed 13 unit/HTTP/MockMvc tests plus 5 PostgreSQL Testcontainers tests, with zero failures, errors or skips. The new database integration test revokes and restores an analytics view grant and verifies readiness and liveness over HTTP.
- **Manual check** — Start the stack using the [README](../README.md), call the health endpoints, inspect `X-Correlation-ID`, and open Swagger UI in the default local profile. See the [API contract](API_CONTRACT.md) for headers, CORS, and error codes.
- **Scope** — Validation request fixtures are test-only. Business endpoints, authentication and LLM integration are scheduled separately. Redis health is checked by Compose.

### Phase 3 engineering review

- MVC advice preserves a directly declared exception HTTP status while omitting its reason. Method validation reports the public binding name where one is declared. MockMvc asserts both behaviors.
- OpenAPI uses a same-origin server URL derived from the configured context path. A request-derived host is excluded from the specification, as verified in MockMvc.
- PostgreSQL integration tests now withdraw read access from each probe relation independently. In each case readiness returns 503, liveness stays healthy, and readiness recovers after restoring the grant.
- Updated the embedded Tomcat modules together from 10.1.55 to 10.1.62 under the existing Spring Boot parent. [Apache Tomcat security fixes](https://tomcat.apache.org/security-10)
- Re-ran `./mvnw clean verify` with Docker Desktop socket overrides. All 13 unit/HTTP/MockMvc tests and 5 PostgreSQL integration tests passed with zero failures or skips. Both HTTP test contexts started Tomcat 10.1.62, and the executable JAR contains the matching core, WebSocket, and EL modules.

## Phase 4 report

- **Backend** — The `auth` package adds registration, login, refresh, logout, current-user and CSRF endpoints. BCrypt protects passwords. Spring Security validates short-lived bearer JWTs and requires a masked CSRF header for cookie-based auth actions. Refresh values are random, hashed at rest and rotated under a shared user-row lock. Replayed tokens revoke their family.
- **Database** — App migration V2 adds an atomic fixed-window login counter per client address. An indexed periodic cleanup removes expired windows. No analytics schema changes were needed.
- **Frontend** — `features/auth` adds responsive forms, protected account routing, profile loading and logout. React Hook Form and Zod validate input. Zustand stores access tokens in memory. Separate Axios clients handle cookie and bearer operations, with one refresh per tab and at most one retry per protected request.
- **Backend verification** — `./mvnw clean verify` with Docker Desktop socket overrides passed 14 unit/HTTP/MockMvc tests and 9 PostgreSQL Testcontainers tests. Tests covered JWT expiry/issuer/signature, duplicate registration, the CSRF header and cookie, bearer authorization, token rotation/replay, concurrent refresh, secure cookie attributes, logout, and throttling.
- **Frontend verification** — Clean `npm ci`, formatting, lint, typecheck, 17 Vitest tests and the production build passed. `npm audit` reported zero vulnerabilities. DOM tests covered forms and protected routes. Axios adapter tests covered concurrent 401s and expired refresh handling.
- **Live smoke** — The packaged API behind the Vite proxy passed registration, login, profile, CSRF rejection, refresh rotation and logout using an HTTP cookie jar and disposable Compose database. The test verified that the generated password, JWT signing key, access tokens and refresh values did not appear in application logs.
- **Manual check** — Follow the [browser verification guide](../README.md#verify-authentication-in-the-browser). The [API contract](API_CONTRACT.md#authentication-api) describes the protocol and configuration.
- **Limitations** — A valid access JWT can outlive logout until its short expiry. Concurrent refresh from separate browser tabs can trigger replay protection. A production proxy needs a trusted client-address policy. Live smoke exercised HTTP and cookie handling; browser interaction was covered by DOM tests.

### Phase 4 engineering review

- CSRF and refresh cookies use the configured servlet context plus the auth route prefix. A controller regression test verifies clearing a cookie under a non-root context.
- Refresh lifecycle timestamps use PostgreSQL’s microsecond precision. Replacement revocation times are clamped to the corresponding row’s creation time. An integration test verifies that an expired refresh produces no successor.
- The Axios request interceptor rechecks the original session generation immediately before sending a retry. An adapter test changes the session after a retry is queued and verifies that the stale request is canceled.
- `./mvnw clean verify` passed 15 unit/HTTP/MockMvc tests and 10 PostgreSQL integration tests with zero failures or skips. Frontend formatting, lint, typecheck, all 18 tests, and the production build passed. `npm audit` reported zero findings. No migration or dependency versions changed.

## Phase 5 report

- **Gateway** — The `llm` package implements text and validated Java record responses with provider-neutral results, token usage and safe failure reasons. The provider-check prompt and deterministic mock fixtures live under `resources/prompts`.
- **Provider** — Spring AI 1.1.8 uses the Gemini Developer API through the Google SDK. The API key and model ID come from environment-backed Spring AI properties. Mock mode is the default.
- **Resilience** — The SDK applies the per-attempt HTTP deadline. One gateway retry loop respects the attempt and elapsed-time budgets, and a Resilience4j circuit breaker gates calls. Quota and non-transient failures return immediately. Micrometer tracks sanitized outcomes, duration and available token counts.
- **Verification** — On 2026-11-29, `./mvnw clean verify` on Java 21 with Docker Desktop socket overrides passed 32 unit/HTTP tests and 10 PostgreSQL Testcontainers tests. Phase 5 tests covered deterministic mock responses, strict structured output, sanitized failure mapping, usage, circuit breaking, retry budgets, and actual SDK timeout and single-attempt behavior against a loopback fake server. The optional live Gemini test was skipped by default.
- **Manual check** — The [AI integration guide](AI_INTEGRATION.md) describes obtaining an API key, choosing a supported Free Tier model, configuring it, and opting into the live test.
- **Live verification** — On 2026-11-29, the opt-in `GeminiLiveIT` passed against the model configured in `.env`. A synthetic structured request returned the expected status through the Spring AI gateway.
- **Review verification** — On 2026-11-29, Java 21 `./mvnw clean verify` passed 35 unit/HTTP tests and 10 PostgreSQL Testcontainers tests. New regression tests covered circuit recovery on rate limiting, interruption of the transient failure streak, and unexpected adapter failure metrics. The live test was skipped in this run.
- **Limitations** — The live smoke test covers one request. Quota and sustained throughput remain unverified. Circuit state and usage counters are per process. Phase 5 exposes no prompt endpoint and ships only the synthetic provider-check template.

## Phase 14 report

- **Query History & Schema Explorer** — Added owner-scoped paginated `GET /api/v1/queries` (`page`, `size`, `search`, `status`, `from`, `to`) and read-only `GET /api/v1/schema` and `GET /api/v1/schema/glossary` backed by `SchemaRegistryService`.
- **Observability, Audit & Retention** — Added Micrometer instrumentation (`querysense.requests`, `querysense.clarification.rounds`, `querysense.db.query.duration`, `querysense.sql.validation.failures`, `querysense.cache.access`) alongside existing `querysense.llm.*` metrics, protected `/actuator/metrics/**`, `/actuator/info`, and `/actuator/prometheus/**` behind JWT auth, added `AuditService` structured + DB audit events, and implemented `RetentionService` + `V4__audit_retention_and_history_indexes.sql`.
- **Frontend** — Built `/history` (`QueryHistoryPage`), `/schema` (`SchemaExplorerPage`), and `/settings` (`SettingsPage`) displaying measured query metadata, approved catalog details, and local UI preferences.

## Phase 16 report

- **Deployment** — Kept Neon as the hosted database and added an opt-in local PostgreSQL overlay with private PostgreSQL and Redis volumes. The default Compose stack publishes only Nginx. The root Dockerfile serves the browser and API from one image.
- **Verification** — Java 21 `./mvnw clean verify -Devaluation.browser=true -Devaluation.output=target/phase16-evaluation` passed 175 unit and HTTP tests and 30 integration tests. One live Gemini test was skipped. Frontend format, lint, typecheck, production build, 27 Vitest tests and two route-mocked Chromium scenarios passed. The backend suite also passed the real-backend Chromium scenario with a deterministic provider. Vite reported its existing bundle-size warning.
- **Containers and demo** — `docker build -t querysense-combined:phase16 .` and `./scripts/smoke-compose.sh querysense-combined:phase16` passed. Smoke checks covered fresh PostgreSQL initialization, Nginx routing, protected API responses, and combined-image startup under a 512 MB container limit. The demo replay passed 66 unit and 15 integration tests.
- **Repository review** — Local environment files are ignored, and a targeted working-tree secret-pattern scan found no matching key or token formats. Workflow YAML, shell syntax, Compose configuration, and diff checks passed. Hosted deployment, a GitHub-hosted Actions run, sustained load at 512 MB, and live cloud benchmark remain unverified.
- **Review rerun** — The release smoke passed with conflicting host environment settings, confirmed zero published backend, Redis, and PostgreSQL ports, and verified the Secure CSRF cookie attribute in the combined image. Java verification and all three Playwright scenarios passed again.
