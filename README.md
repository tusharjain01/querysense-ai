# QuerySense AI

QuerySense AI is a Text-to-SQL portfolio project for synthetic e-commerce analytics. The stack includes a Spring Boot API, a React frontend, Neon-hosted PostgreSQL, and optional local Redis.

## Use hosted PostgreSQL on Neon

Keep the direct Neon connection string in `DATABASE_URL` in the ignored root `.env`, along with the four database role passwords and JWT signing key. Spring derives both TLS URLs from the Neon hostname. The connection pools authenticate with their restricted QuerySense runtime roles. The owner passwords are used only for explicit schema setup and analytics seeding.

Export `.env` from the repository root. First-time provisioning uses Python 3 and a current PostgreSQL client.

```sh
set -a
. ./.env
set +a
sh infra/neon/bootstrap.sh
```

On a fresh branch, apply the SQL once from the repository root. Set `NEON_HOST` to the direct hostname from your connection string. Apply only missing scripts on an existing schema.

```sh
PGSSLMODE=require PGCHANNELBINDING=require PGPASSWORD="$APP_MIGRATION_PASSWORD" \
  psql -X -w -v ON_ERROR_STOP=1 --single-transaction -h "$NEON_HOST" \
  -U querysense_app_owner -d querysense_app \
  -f backend/src/main/resources/db/migration/app/V1__application_tables.sql \
  -f backend/src/main/resources/db/migration/app/V2__login_rate_limits.sql

PGSSLMODE=require PGCHANNELBINDING=require PGPASSWORD="$ANALYTICS_MIGRATION_PASSWORD" \
  psql -X -w -v ON_ERROR_STOP=1 --single-transaction -h "$NEON_HOST" \
  -U querysense_analytics_owner -d querysense_analytics \
  -f backend/src/main/resources/db/migration/analytics/V1__analytics_tables_and_views.sql
```

Run Spring Boot from the same shell, or start the backend container from the repository root. Compose reads `.env` directly.

```sh
cd backend
./mvnw spring-boot:run
```

```sh
docker compose up -d --build --wait backend
curl -fsS http://127.0.0.1:8080/actuator/health/readiness
```

Backend startup requires both schemas to be in place. The frontend can use its existing Vite proxy. This setup creates fresh Neon databases. Existing local users and other records require an explicit data transfer before cutover. See the [hosted database notes](docs/DATABASE_DESIGN.md#hosted-postgresql-on-neon).

## Run the frontend locally

Use Java 21 for a host-run backend and Node 24 LTS for the frontend. Start Vite in a separate terminal.

```sh
cd frontend
npm ci
npm run dev
```

Open [the local frontend](http://127.0.0.1:5173) and select **Check connection**. The [backend readiness endpoint](http://127.0.0.1:8080/actuator/health/readiness) checks access to both Neon databases.

After signing in and opening the workspace for the first time, take or skip the guided tour. It introduces natural-language analytics, the Schema Explorer, and the Business Glossary. Tour dismissal is saved for the account in the current browser.

## Verify authentication in the browser

With both apps running, open [the registration page](http://127.0.0.1:5173/register), create a synthetic account, then sign in. The protected `/account` route loads the current profile. Reload the page to exercise refresh-cookie rotation, then select **Sign out** and confirm that revisiting `/account` redirects to sign-in. The frontend uses the Vite same-origin proxy. Production must use HTTPS and a backend-only signing key. See the [authentication API contract](docs/API_CONTRACT.md#authentication-api).

## Synthetic data

After bootstrap, choose one dataset for an empty analytics database. Run the following from `backend/` in the shell with exported credentials.

```sh
./mvnw spring-boot:run -Dspring-boot.run.profiles=seed -Dspring-boot.run.arguments="--querysense.seed.size=small"
# Or start with the larger demo on an empty analytics database
./mvnw spring-boot:run -Dspring-boot.run.profiles=seed -Dspring-boot.run.arguments="--querysense.seed.size=demo --querysense.seed.value=42 --querysense.seed.orders=100000"
```

See the [database design](docs/DATABASE_DESIGN.md) for privileges, fixture settings, and schema diagrams.

## PostgreSQL vector support

The Neon bootstrap enables pgvector in `querysense_app.vector_store`. From a `psql` connection to that database, verify with `SELECT extversion FROM pg_extension WHERE extname = 'vector';`. A sample vector distance is `SELECT '[1,2]'::vector_store.vector OPERATOR(vector_store.<->) '[4,6]'::vector_store.vector;`, which returns `5`.

## LLM provider

The backend defaults to a deterministic mock. To configure Gemini or opt into the live connectivity test, follow the [AI integration guide](docs/AI_INTEGRATION.md). Keep `GEMINI_API_KEY` in the backend environment.

## Source layout

- `backend/src/main/java/com/querysense` holds the Spring Boot entry point and parent package for business features. Actuator supplies operational health. Profile files sit in `backend/src/main/resources`.
- `frontend/src/app` holds route composition. `frontend/src/features/connectivity` owns the landing page and health client. Shared shadcn/ui components live in `frontend/src/components/ui`, with CLI configuration in `frontend/components.json`.

Vite proxies health requests during local development. A deployed SPA will need a reverse proxy for health and an HTML fallback for client-side routes.

## Verify

```sh
cd backend
./mvnw verify
```

Maven `test` runs the unit tests and HTTP smoke tests without Docker. Maven `verify` additionally runs PostgreSQL Testcontainers using Docker. On macOS Docker Desktop, if the default socket is unavailable, run `DOCKER_HOST=unix://$HOME/.docker/run/docker.sock TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock ./mvnw verify`.

```sh
cd frontend
npm ci
npm run lint
npm run format:check
npm run typecheck
npm test
npm run build
```

See the [implementation plan](docs/IMPLEMENTATION_PLAN.md), [verification log](docs/PROGRESS.md), and [architecture](docs/ARCHITECTURE.md).
