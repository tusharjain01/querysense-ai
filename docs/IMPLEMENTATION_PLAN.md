# Implementation plan — 16 phases

Read AGENTS.md and relevant specifications. Implement only requested phase, inspect repo, explain plan, add tests, run checks, update PROGRESS.md. Each phase below is a Codex task. See [implementation progress](PROGRESS.md) for phase status and verification evidence.

## Phase 1 — Project initialization

**Codex instruction:** Initialize Java 21 Maven backend and React TypeScript Vite frontend; verify stable dependency compatibility, establish feature-based source structure, configure Tailwind CSS, shadcn/ui, ESLint, Prettier, React Router and strict TypeScript, and add separate Spring profiles, persistent local PostgreSQL and Redis, Actuator health and a connectivity page.

**Implementation outline.** Use a single Java 21 executable JAR rooted at `com.querysense`, with future feature packages under that root. Pin the Maven wrapper and npm dependency graph. Start with Actuator as the only HTTP surface and use a Vite development proxy so the connectivity check remains same-origin. Run PostgreSQL and Redis through loopback-only Compose bindings and declare separate development volumes. Use Redis append-only persistence. Keep the PostgreSQL password in the developer’s ignored environment file. Verify service health independently of the API. The React entry point mounts the router; route-specific UI and client logic live together by feature.

**Acceptance gate:** Maven verify passes. A clean npm install, lint, format check, typecheck, route and health-client smoke tests, and production build pass. Confirm direct and proxied health responses and healthy Compose services.

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Phase 2 — Database and synthetic data

**Codex instruction:** Create two databases with separate runtime and migration credentials; versioned SQL scripts, views, explicit datasources, JPA app only, deterministic fixture/demo generator, constraints and indexes.

**Implementation outline.** Keep app metadata and analytics in separate databases. Set up one migration owner and one runtime login per database, with the analytics reader restricted to approved views. Apply versioned SQL scripts explicitly as each owner. Use an opt-in transactional seed command for the small and demo presets. Seed reproducible e-commerce fixtures with known totals and assert those totals through the reader connection.

**Acceptance gate:** Testcontainers migrations and denied access using runtime roles; fixture totals consistent.

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Phase 3 — Common backend infrastructure

**Codex instruction:** Implement RestControllerAdvice, typed errors, validation, trace IDs, CORS, OpenAPI and health endpoints.

**Implementation outline.** Add the shared error contract, request validation and correlation IDs. Centralize mapping from exceptions to sanitized HTTP responses. Wire the exact frontend origin policy and generate OpenAPI for implemented routes.

**Acceptance gate:** MockMvc tests cover validation, sanitized errors, trace IDs, structured logs, CORS and OpenAPI. Real PostgreSQL HTTP tests verify that a failed readiness probe leaves liveness healthy.

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Phase 4 — Authentication and authorization

**Codex instruction:** Register/login/refresh/logout/me, password hash, JWT, rotation, rate limits, ownership; frontend forms/protected routes/refresh handling.

**Implementation outline.** Keep credentials and refresh-token family state in app metadata. Hash passwords, rotate refresh tokens transactionally, and apply rate limits to authentication routes. Bind the current-user route to the validated JWT subject. Verify request CSRF, cookie flags, refresh-family reuse, and the login limit. Conversation ownership checks will accompany the conversation routes.

**Acceptance gate:** Tests for registration and login, JWT expiry, refresh rotation/reuse, CSRF, login throttling, frontend form validation, single-flight refresh and protected UI.

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Phase 5 — LLM integration

**Codex instruction:** Implement LlmGateway, Spring AI Gemini adapter and deterministic mock; config, prompts, timeout, retry/circuit breaker, usage.

**Implementation outline.** Use Gemini as the cloud candidate and verify free-tier availability for the configured model and region at implementation time. Keep the model ID and API key server-side. Select the deterministic adapter by configuration for local development and CI, and test provider failures without spending quota.

**Acceptance gate:** Offline tests cover deterministic fixtures, structured DTO validation, provider failure mapping, retry bounds, timeout, breaker and token accounting. Live Gemini smoke is opt-in. No arbitrary prompt endpoint.

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Phase 6 — Schema and semantic layer

**Codex instruction:** Extract approved view metadata, registry YAML, joins/grain, synonyms, startup checks and cache.

**Implementation outline.** Build an approved catalog from database metadata and semantic definitions. Describe measure grain, compatible dimensions, and legal join routes. Give intent recognition and generation the same versioned semantic context.

**Acceptance gate:** Tests for metric compatibility, fan-out and approved context.

**Implemented.** The registry loads five approved views through the analytics runtime data source and validates a versioned catalog at startup. It resolves all six metrics through directed, grain-preserving join paths, links synonyms deterministically, and renders context for selected metrics and dimensions. See [semantic layer](SEMANTIC_LAYER.md) and [verification status](PROGRESS.md).

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Phase 7 — Intent recognition

**Codex instruction:** Typed records/enums, structured extraction, validate IDs/filters and relative dates with Clock; unsupported vs ambiguous.

**Implementation outline.** Treat model output as an untrusted proposal. Resolve metric and dimension identifiers against the catalog, type-check filter values, and resolve calendar boundaries using a configurable business timezone and injectable clock.

**Acceptance gate:** 30+ fixtures including malformed output and time boundaries.

**Implemented.** The internal intent service uses the versioned structured prompt, validates the proposal against the catalog, and resolves supported periods in Java. See the [intent contract](API_CONTRACT.md#structured-query-intent) and [verification status](PROGRESS.md).

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Phase 8 — Clarification engine

**Codex instruction:** Strategy detectors, merge candidates, stable options, free-text resolver, defaults, prioritized questions, four-round cap.

**Implementation outline.** Run deterministic ambiguity rules over the validated intent and its candidates. Ask the highest-priority question using stable option IDs. Preserve resolved fields across answers and finish unsupported or exhausted turns with a typed outcome.

**Acceptance gate:** Unit and multi-turn tests proving no resolved capability for incomplete intent.

**Implemented.** Eight Spring-managed detectors feed a one-question policy. Stable options, bounded free-text fallback, field-scoped merging, revalidation, and visible defaults are documented in the [clarification engine guide](CLARIFICATION_ENGINE.md).

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Phase 9 — Conversation management

**Codex instruction:** Durable state/messages, Redis TTL cache, state transitions, follow-up patches, ownership, version and idempotency/lease.

**Implementation outline.** Persist messages and intent snapshots in PostgreSQL. Scope every lookup to the authenticated owner, guard writes with optimistic version and idempotency keys, and version cached projections so Redis loss can be recovered from the database.

**Acceptance gate:** Test cache loss, concurrent requests, replay and context preservation.

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Phase 10 — SQL generation

**Codex instruction:** Generate schema-grounded candidates with named params; build canonical plan/compiler for supported operations and enforce metric grain; no direct execution.

**Implementation outline.** Compile supported operations from approved objects and typed filters into parameterized SQL. Validate grouping grain, joins, and result aliases before forwarding a candidate to the independent SQL policy module.

**Acceptance gate:** Tests for ranking, aggregation, dates, joins and semantic mismatch.

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Phase 11 — SQL validation and security

**Codex instruction:** Fail-closed JSqlParser AST checks, approved objects/functions/joins, parameter matching, limits, restricted DB role and validated query capability.

**Implementation outline.** Require a fully inspected read-only AST with approved objects, functions and constructs. Match parameter bindings against the parsed query. Give execution a validated-query type so raw provider output cannot bypass this boundary.

**Acceptance gate:** Regression tests and actual DB privilege tests.

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Phase 12 — Execution and orchestration

**Codex instruction:** Restricted JDBC, bounded typed results, deadline, repair once, orchestration and history snapshots; REST message variants, CSV protection.

**Implementation outline.** Execute only validated queries through the restricted analytics datasource. Apply statement deadlines and row limits, map JDBC values to typed results, and persist bounded snapshots for reload and export. Bound repair to a single eligible recovery attempt.

**Acceptance gate:** End-to-end mock ambiguity -> clarification -> actual DB results; rejected queries never execute.

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Phase 13 — Frontend workspace

**Codex instruction:** Build responsive chat/sidebar, clarification, result table/chart/SQL, assumptions, metrics, export, reload and error states.

**Implementation outline.** Build the chat and clarification flow first, then add accessible results, SQL preview and assumptions. Keep server state in TanStack Query and limit local store state to UI concerns. Verify keyboard navigation and a multi-turn mock flow.

**Acceptance gate:** Lint/typecheck/build/unit and Playwright mock flows.

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Phase 14 — History/schema/observability

**Codex instruction:** Owned paginated history, approved glossary endpoints, settings, metrics/audit and retention.

**Implementation outline.** Add owner-scoped history filters and export, plus a browseable glossary from the approved catalog. Instrument aggregate timings and counters with low-cardinality labels and avoid recording query results or credentials in logs.

**Acceptance gate:** API/UI tests for access, filters, empty/error states; safe metrics.

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Phase 15 — Testing and AI evaluation

**Codex instruction:** Expand fixture/regression tests; labelled 200-case dataset; baseline and enhanced benchmark, checkpointed live runner.

**Implementation outline.** Cover the known-result dataset, ambiguity decisions and SQL policy regressions. Compare direct generation and clarification-assisted results on the same labeled prompts. Report clarification accuracy, execution correctness, rejection behavior, latency and cost with explicit sample sizes.

**Acceptance gate:** CI passes or blockers recorded; actual report or explicitly NOT RUN.

**Implemented.** The [evaluation guide](../evaluation/README.md) records the coverage audit, deterministic benchmark and opt-in cloud runner. Generated reports identify mock measurements explicitly.

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Phase 16 — Deployment and documentation

**Codex instruction:** Multi-stage Docker, Nginx, Compose, GitHub Actions, README, ADRs and demo script; final secret/dependency review.

**Implementation outline.** Package the API and SPA into production images and serve through Nginx. Run verification in GitHub Actions against the deterministic mock, document startup from a clean checkout, and finish with a reproducible interview walkthrough.

**Acceptance gate:** Clean checkout mock startup and demo, builds/tests reported; no invented deployment URL.

**Implemented.** The [deployment guide](DEPLOYMENT.md) documents default and local Compose, a single-image hosting option, and the deterministic CI workflow. The [progress report](PROGRESS.md) records local verification and outstanding hosted checks.

**Before advancing:** report files changed, actual verification commands/outcomes, code flow, decisions, limitations and manual steps. Update progress and API/architecture docs if contracts changed.

## Recommended sequencing
Weeks 1–2 foundation (1–4), week 3 AI/schema (5–6), weeks 4–5 core clarification (7–9), weeks 6–7 SQL pipeline (10–12), weeks 8–9 UI/support (13–14), weeks 9–10 evaluation/release (15–16). Estimate only. If scope is too large, defer refresh-token rotation UI polish, extra charts, and monitoring beyond minimum only by explicitly documenting changes; never defer critical safety gates.
