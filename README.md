# QuerySense AI

QuerySense AI is a Text-to-SQL portfolio project for synthetic e-commerce analytics. The local stack includes the API, frontend connectivity page, PostgreSQL database foundation and Redis.

## Run locally

Use Java 21, Docker with Compose, and Node 24 LTS. The frontend also accepts Node 22.13+ within the 22.x line and Node 26. The backend includes the Maven Wrapper.

From the repository root, create `.env` from `.env.example` on first setup and fill in `POSTGRES_PASSWORD` and the four database role passwords with distinct local-only values. Generate the backend-only `AUTH_JWT_SECRET` with `openssl rand -base64 32` and set it in the ignored `.env`. Use shell-compatible assignments in this file. Run these commands from the repository root.

```sh
set -a
. ./.env
set +a
docker compose up -d --wait
sh infra/postgres/bootstrap.sh
```

Start the API in the shell where you exported the credentials. The default profile applies both Flyway tracks on startup. Start the frontend in a separate terminal.

```sh
cd backend
./mvnw spring-boot:run
```

```sh
cd frontend
npm ci
npm run dev
```

Open [the local frontend](http://127.0.0.1:5173) and select **Check connection**. Expect **Backend is reachable**. Stop the API and check again to see the unavailable state. You can also run `curl -fsS http://127.0.0.1:8080/actuator/health` and expect `"status":"UP"` when the API and database probes are healthy. Check `/actuator/health/liveness` for process health and `/actuator/health/readiness` for runtime database access. In the default development profile, open [Swagger UI](http://127.0.0.1:8080/swagger-ui.html). See the [API contract](docs/API_CONTRACT.md) for correlation headers, CORS and error responses.

PostgreSQL and Redis publish loopback ports only. Compose checks their startup independently of Spring Boot. PostgreSQL readiness requires an authenticated query against the configured database, and Redis readiness requires a successful ping. PostgreSQL stores data in a named volume, and Redis uses append-only persistence in its own volume. Use `docker compose down` to stop the services and keep both volumes. PostgreSQL uses the password during initial volume setup. An existing volume retains its existing password.

## Verify authentication in the browser

With both apps running, open [the registration page](http://127.0.0.1:5173/register), create a synthetic account, then sign in. The protected `/account` route loads the current profile. Reload the page to exercise refresh-cookie rotation, then select **Sign out** and confirm that revisiting `/account` redirects to sign-in. The frontend uses the Vite same-origin proxy. Production must use HTTPS and a backend-only signing key. See the [authentication API contract](docs/API_CONTRACT.md#authentication-api).

## Synthetic data

After bootstrap, choose one dataset for an empty analytics database. Run the following from `backend/` in the shell with exported credentials.

```sh
./mvnw spring-boot:run -Dspring-boot.run.profiles=seed -Dspring-boot.run.arguments="--querysense.seed.size=small"
# Or start with the larger demo on an empty analytics database
./mvnw spring-boot:run -Dspring-boot.run.profiles=seed -Dspring-boot.run.arguments="--querysense.seed.size=demo --querysense.seed.value=42 --querysense.seed.orders=100000"
```

See the [database design](docs/DATABASE_DESIGN.md) for privileges, fixture settings, and schema diagrams. To check fixture data with the reader login, run this from the repository root after seeding.

```sh
docker compose exec -T -e ANALYTICS_DB_PASSWORD postgres sh -ec 'PGPASSWORD="$ANALYTICS_DB_PASSWORD" psql -X -h postgres -d querysense_analytics -U querysense_analytics_reader -c "SELECT status, count(*) FROM analytics.orders GROUP BY status ORDER BY status"'
```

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
