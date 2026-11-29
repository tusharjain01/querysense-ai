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

## Proposed zero-cost portfolio deployment

Use one Render Hobby **Free Web Service** for Java 21 and the compiled Vite frontend, existing Neon Free PostgreSQL for durable storage, and Upstash Free Redis for the cache. Render supplies an HTTPS `onrender.com` URL. Keep the browser and API on that origin so the existing secure, SameSite cookies and CSRF flow keep working. This is a deployment proposal and has not been deployed. [Render Free Web Services](https://render.com/docs/free)

| Component | Plan and operating limit |
|---|---|
| React and Spring Boot | One Render Free Web Service. Verify that the JVM stays within 512 MB under the demo workload. Render sleeps after 15 minutes idle and documents a wake-up of about one minute. [Render pricing](https://render.com/pricing) · [Free service limits](https://render.com/docs/free) |
| PostgreSQL | Use the existing `querysense_app` and `querysense_analytics` Neon databases with separate runtime roles. Neon advertises 1 GB and 100 CU-hours per Free project. The two databases share that project's allowance when hosted in the same project. [Neon Free plan](https://neon.com/blog/neon-free-plan-1-gb-per-project) |
| Redis | Use one Upstash Free database with TLS and credentials. It includes 500,000 commands per month. [Upstash pricing](https://upstash.com/pricing/redis) |
| LLM | Start with `LLM_PROVIDER=mock` for deployment smoke tests. Enable a Gemini model listed on the Free Tier after verification. Leave Groq disabled until its account and JSON-capable model are confirmed on the Free Tier. [Gemini pricing](https://ai.google.dev/gemini-api/docs/pricing) · [Groq billing](https://console.groq.com/docs/billing-faqs) |

### Implementation sequence

1. Build a deployment-only multi-stage image that packages `frontend/dist` as Spring Boot static resources. Add SPA forwarding for known client routes and preserve API, Actuator and asset routing. Keep local Docker Compose available.
2. Bind the application to `0.0.0.0` and the host-provided `PORT`. Use secure cookies, a unique JWT secret and restricted Neon runtime credentials. Configure Redis over TLS through Spring Boot's Redis URL or equivalent environment properties. Check the required versioned SQL scripts have been applied from an administrative environment. Keep schema-owner credentials out of the web service.
3. Test the image locally at the free instance's memory limit. Start with small JDBC pools. Check memory and cold start with signup, login and refresh, a clarification turn, a query, and Redis reconnect. Use process liveness for recurring checks to avoid unnecessary database pings, and verify database readiness during deployment smoke tests.
4. Deploy to Render Free and test the public HTTPS URL with mock AI. Verify SPA reloads, secure cookies, CSRF, Redis-backed cache recovery, and the Neon analytics role. Then enable free-tier Gemini and test one synthetic request.

Create the Render workspace without a payment method and stay on the Free plans. Render documents suspension after its included bandwidth is exhausted and disables new builds when the build allowance runs out without a payment method. Accept cold starts and quota exhaustion. Avoid always-on pings and paid plan upgrades. [Render quota behavior](https://render.com/docs/free)
