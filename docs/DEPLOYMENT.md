# Deployment and operations

## Container layouts

- **Default Compose.** Nginx serves the React SPA and proxies API and health requests to the backend. Nginx is the only service published to the host. Redis is internal and uses its Compose volume. PostgreSQL is hosted on Neon. Run `docker compose --profile app up -d --build --wait`.
- **Isolated local stack.** Add `-p querysense-local --env-file .env.local -f compose.yaml -f compose.local.yaml` to your Compose command. This adds a private PostgreSQL service with a persistent volume and initializes both databases, least-privilege roles, schema scripts, and a small fixture on first boot. See the [setup instructions](../README.md#run-locally). Keep the original environment file for an existing volume. Changing the file does not rotate existing PostgreSQL passwords. Apply future schema updates explicitly. Regular `down` preserves data.
- **Debug ports.** Add `-f compose.yaml -f compose.debug.yaml` to publish backend and Redis on loopback for Vite or Swagger. Apply the local PostgreSQL override too if needed. Default Nginx routing exposes API and health, so Swagger can be reached directly via the debug backend port when enabled.
- **Single image.** The root `Dockerfile` compiles React and embeds its assets in Spring Boot. Known client routes forward to the SPA, while API and health routing remain separate. The image uses the production profile and honors the host-provided `PORT`.

## Neon bootstrap

Create `querysense_app` and `querysense_analytics` in a Neon project. In a trusted administrative shell, supply the direct Neon connection string and four role passwords, then run `sh infra/neon/bootstrap.sh`. Apply only missing versioned scripts using the respective owner roles.

| Database | Apply in order |
|---|---|
| `querysense_app` | `V1__application_tables.sql`, `V2__login_rate_limits.sql`, `V3__conversation_idempotency.sql`, `V4__audit_retention_and_history_indexes.sql` under `db/migration/app` |
| `querysense_analytics` | `V1__analytics_tables_and_views.sql` under `db/migration/analytics` |

Use `psql -X -v ON_ERROR_STOP=1 --single-transaction` with TLS and the appropriate owner credentials. See the [database design](DATABASE_DESIGN.md) for role details. To seed an empty Neon analytics database, run the existing seed profile with the analytics owner credentials in that administrative shell. Keep schema-owner credentials out of the running web service. A deployment should use explicit TLS JDBC URLs and the two restricted runtime passwords.

## Proposed $0 Render rollout

Create a Hobby workspace with no payment method and manually select **Free** for one Docker Web Service. Set the build context to the repository root and use the root `Dockerfile`. Render provides HTTPS. Because the app and API share one origin, the existing secure cookies and CSRF flow can run without cross-origin allowances. Free services sleep after idle time and may suspend when quotas are exhausted. [Render free service limits](https://render.com/docs/free)

Set these values in the host's environment:

| Category | Settings |
|---|---|
| Network | `SERVER_ADDRESS=0.0.0.0`; Render supplies `PORT` |
| Auth | `AUTH_JWT_SECRET` from `openssl rand -base64 32`; `AUTH_SECURE_COOKIES=true` |
| Database | `APP_DB_URL`, `APP_DB_USER`, `APP_DB_PASSWORD`, `ANALYTICS_DB_URL`, `ANALYTICS_DB_USER`, `ANALYTICS_DB_PASSWORD` |
| Redis | `SPRING_DATA_REDIS_URL` with the Render Key Value **Internal URL** from the same workspace and region, or the TLS `rediss://` URL from an external provider |
| AI | `LLM_PROVIDER=mock`, `LLM_FALLBACK=none` initially |
| Sizing | Start with `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=55`, `APP_DB_POOL_SIZE=2`, and `ANALYTICS_DB_POOL_SIZE=2` |

Use `/actuator/health/liveness` for recurring host checks and verify `/actuator/health/readiness` after rollout. Keep cloud secrets in the host's encrypted settings. Use Neon Free and Upstash Free if those plans fit your quotas. Enable free-tier Gemini only after the mock smoke passes and provider quota is confirmed. [Neon Free plan](https://neon.com/blog/neon-free-plan-1-gb-per-project) · [Upstash pricing](https://upstash.com/pricing/redis) · [AI configuration](AI_INTEGRATION.md)

The local 512 MB image smoke covers startup and HTTP routing. It does not measure sustained hosted load, public TLS behavior, or provider quotas. Hosted rollout is a separate verification step.

## CI and local release checks

The [GitHub Actions workflow](../.github/workflows/ci.yml) runs Java and Testcontainers with the browser journey, frontend checks and mocked Playwright tests, and Docker image and HTTP smoke checks. Cloud AI evaluation is opt-in and is outside the workflow. Run `./scripts/smoke-compose.sh` to exercise isolated containers locally. It uses generated fixture credentials and checks that infrastructure ports are private. When given a combined image tag, it also checks for the production CSRF cookie's Secure attribute. Optional `SMOKE_FRONTEND_PORT` and `SMOKE_COMBINED_PORT` avoid port conflicts. Run `./scripts/demo.sh` for the deterministic portfolio scenarios.
