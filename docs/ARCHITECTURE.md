# Architecture

## Current runtime

One Spring Boot executable starts at `com.querysense.QuerySenseApplication`. Future feature packages sit below that root and share one deployable application. In development, the browser calls the exact `/actuator/health` route through Vite. Actuator exposes aggregate, liveness, and readiness health. Readiness verifies runtime access to the application table and approved analytics view. HTTP requests have a correlation ID and a structured completion log. Centralized MVC advice maps application and framework errors to the public JSON contract. Spring Security protects versioned API routes with bearer JWTs and guards cookie-based auth writes with CSRF. The frontend holds the access JWT in memory and uses an HttpOnly cookie to restore a session. Spring uses the primary application pool for JPA and a qualified read-only JDBC pool for analytics. Versioned schema scripts are applied explicitly with each database owner. Both application database connections use hosted Neon. Redis caches active conversation state (metadata, version, latest resolved intent, and pending clarification state) with a configurable 30-minute TTL (`CONVERSATION_CACHE_TTL`), falling back to PostgreSQL rehydration on cache miss or Redis outage.

## Target context
```mermaid
flowchart TD
  UI[React browser] --> API[Spring Boot REST API]
  API --> O[Query orchestrator]
  O --> C[Conversation service]
  C --> APP[(Application PostgreSQL)]
  C --> R[(Redis cache)]
  O --> I[Intent recognition]
  I --> L[LLM gateway]
  L --> P[Cloud provider or mock]
  I --> S[Schema registry and semantic layer]
  O --> A[Clarification engine]
  A --> S
  O --> G[SQL generation]
  G --> L
  O --> V[SQL validation]
  V --> E[Query execution]
  E --> DB[(Restricted analytics views)]
```

## Modules
| Package | Responsibility |
|---|---|
| auth/user | Credentials, tokens, identity |
| conversation | Ownership, durable messages, intent snapshots, optimistic version |
| schema | Approved metadata, glossary, relationships |
| llm | Provider gateway, prompt templates, usage, timeouts |
| intent | Typed extraction, validation, relative dates |
| clarification | Strategy detectors, prioritization, answer resolution |
| generation | SQL generation and bounded repair |
| validation | AST policy, parameter/semantic checks, validated capability |
| execution | Restricted JDBC, typed result mapping |
| orchestration | Coordinates workflow; no direct repository details |
| audit/common/config | Errors, metrics, configuration, audit events |

## State machine
```mermaid
stateDiagram-v2
  [*] --> CREATED
  CREATED --> ANALYZING
  ANALYZING --> AWAITING_CLARIFICATION
  AWAITING_CLARIFICATION --> ANALYZING: answer
  ANALYZING --> GENERATING_SQL: resolved
  GENERATING_SQL --> VALIDATING
  VALIDATING --> EXECUTING
  EXECUTING --> COMPLETED
  EXECUTING --> GENERATING_SQL: bounded recoverable repair
  ANALYZING --> FAILED: unsupported or error
  VALIDATING --> FAILED: policy violation
  GENERATING_SQL --> FAILED: provider error
  EXECUTING --> FAILED: terminal error
  COMPLETED --> ANALYZING: follow-up
  FAILED --> ANALYZING: new request
```
Conversation persists across requests; each query run has its own status. Unsupported is a terminal turn outcome, not a transport error. Only one active turn per conversation. Claim turn atomically in app DB using expectedVersion and clientMessageId; commit before external calls; finalize using compare-and-set. Store request hash and terminal response for replay; mismatched payload under same key conflicts. Expired processing lease must be recovered explicitly (mark failed, never silently replay). Redis is derived cache, version-checked and invalidated/updated after commit; outage falls back to DB. No distributed exactly-once guarantee; read-only execution can repeat after crash, document this.

## Deployment boundaries
Browser talks only to API (same-origin reverse proxy in deployment). App DB credentials cannot access analytics; analytics reader cannot access app DB. Migration credentials separate. LLM receives approved schema and minimal intent, not raw records. CI uses mock provider. Prefer modular monolith; add separate services only after measured need.

## Phase 14 Additions — Query History, Schema Explorer & Observability
- **Audit & Retention (`com.querysense.audit`, `com.querysense.retention`)**: `AuditService` records security/lifecycle events to `app.audit_events` and structured logs without secrets or result rows. `RetentionService` runs scheduled cleanup (`querysense.retention.*`) to null expired `bounded_result` snapshots and prune expired `query_history` and `audit_events` rows (`V4__audit_retention_and_history_indexes.sql`).
- **Observability (Micrometer + Actuator)**: Low-cardinality metrics cover request outcomes (`querysense.requests`), clarification rounds (`querysense.clarification.rounds`), LLM attempts/tokens/circuit blocks (`querysense.llm.*`), database query duration (`querysense.db.query.duration`), SQL AST policy failures (`querysense.sql.validation.failures`), and Redis cache behavior (`querysense.cache.access`). Non-health Actuator endpoints (`/actuator/metrics/**`, `/actuator/info`, `/actuator/prometheus/**`) require JWT authentication.
- **Schema Explorer & History UI**: React routes `/history`, `/schema`, and `/settings` expose owner-scoped paginated query history with measured metrics, the approved `analytics.*` schema/glossary, and local UI preferences.
