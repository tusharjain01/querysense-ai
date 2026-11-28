# Deployment and operations

See the [local setup guide](../README.md) for current bootstrap, startup, and synthetic data commands. The environment and deployment design below describe the target application.

Prerequisites Java 21, Docker Compose, Node supported by selected Vite version, Git. Maven wrapper and npm lockfile. Verify versions in README. Local ports are 5173 for the frontend, 8080 for the backend, and 6379 for optional Redis. The application databases are hosted on Neon. Deployment exposes Nginx only, reverse proxy /api to backend; SPA fallback; HTTPS required for public use.

## Environment
.env.example placeholders: APP_DB_URL, APP_DB_USER, APP_DB_PASSWORD, ANALYTICS_DB_URL, ANALYTICS_DB_USER, ANALYTICS_DB_PASSWORD, MIGRATION_DB_USER, MIGRATION_DB_PASSWORD (separate per DB as needed), REDIS_URL, JWT_SECRET or key paths, LLM_PROVIDER=mock, LLM_MODEL, GEMINI_API_KEY, BUSINESS_TIMEZONE=Asia/Kolkata. Never commit .env. Use secure production secrets and fail startup if required secrets missing. Separate dev/test/prod profiles; mock explicit in prod demo configuration.

## Target commands (after implementation)
```bash
cp .env.example .env
# configure Neon and backend secrets before startup
docker compose up --build backend
# backend
cd backend && ./mvnw verify
# frontend, in separate shell from repo root
cd frontend && npm ci && npm run lint && npm run typecheck && npm test && npm run build
```
Docker multi-stage builds, non-root runtime where feasible, health checks, persistent volumes, migration job before runtime, graceful shutdown, private internal network. Seed deterministic synthetic dataset; never wipe volume on normal startup. Document destructive reset command separately with warning. Mock mode works offline once dependencies/images available; real mode requires cloud network and valid free-tier key/model.

## CI
Backend compile/unit/integration; frontend npm ci/lint/typecheck/unit/build; Docker image build and mock Playwright smoke. Fail on actual failures; no live LLM quota dependency. Protect nonpublic actuator endpoints. Metrics: latency, clarification count, query rejection, provider errors/token usage, cache/pool; low-cardinality labels. Structured trace IDs and sanitized logs. Configurable retention, database backups for durable data, Redis cache disposable. Public demo hosting not selected; free API does not imply free hosting.
