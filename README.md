# QuerySense AI

QuerySense is an analytics workspace for asking questions about synthetic e-commerce data in plain English. A question like “show sales” can mean units or revenue. QuerySense turns the question into a typed intent, asks targeted follow-ups when the meaning is unclear, and generates SQL only after the request resolves.

## What you can do

- Learn what QuerySense AI does and create an account from the homepage. Returning users can sign in from the same screen.
- Register, sign in, and explore the workspace with a first-sign-in tour.
- Run analytics queries, choose clarification options, or answer in free text. Review results, assumptions, and generated SQL, then export eligible results as CSV.
- Reopen earlier conversations, search query history, and explore approved views and business definitions.
- Use deterministic mock AI for local testing or configure Gemini with optional OpenRouter failover.

## Architecture

```mermaid
flowchart LR
    B[Browser] --> N[Nginx and React SPA]
    N --> S[Spring Boot modular monolith]
    S --> A[(Application PostgreSQL)]
    S --> R[(Redis cache)]
    S --> G[AI gateway]
    S --> V[SQL validation and execution]
    V --> D[(Read-only analytics views)]
    G --> M[Mock, Gemini, or OpenRouter]
```

**Stack** — Java 21, Spring Boot, Spring AI, Spring Security, Maven, PostgreSQL, Redis, JDBC, JSqlParser and Resilience4j. The frontend uses React, TypeScript, Vite, Tailwind, shadcn/ui and TanStack Query. Verification uses JUnit, Testcontainers, Vitest, Testing Library and Playwright.

See the [architecture](docs/ARCHITECTURE.md), [database design](docs/DATABASE_DESIGN.md), and [decision records](docs/decisions/README.md).

## Run locally

For a self-contained synthetic demo, use Docker Compose v2, OpenSSL, and a shell. From the repository root, create a new ignored environment file with generated secrets. Keep the file if you plan to reuse its PostgreSQL volume.

```sh
(
  set -C
  umask 077
  {
    for key in POSTGRES_PASSWORD APP_MIGRATION_PASSWORD APP_DB_PASSWORD ANALYTICS_MIGRATION_PASSWORD ANALYTICS_DB_PASSWORD; do
      printf '%s=%s\n' "$key" "$(openssl rand -hex 24)"
    done
    printf 'AUTH_JWT_SECRET=%s\nLLM_PROVIDER=mock\n' "$(openssl rand -base64 32)"
  } > .env.local
)

docker compose -p querysense-local --env-file .env.local \
  -f compose.yaml -f compose.local.yaml --profile app up -d --build --wait
```

Open [http://127.0.0.1:5173](http://127.0.0.1:5173). PostgreSQL initializes both databases, restricted roles and a small synthetic fixture on the first boot of a fresh volume. Register a synthetic account, sign in, and try **Show analytics → List → Orders**. Default Compose publishes only the loopback frontend port. If another stack already uses port 5173, choose a different `FRONTEND_PORT` in `.env.local`.

To use your existing Neon databases, fill the runtime settings in an ignored `.env` using [.env.example](.env.example), apply the versioned schema once, and run `docker compose --profile app up -d --build --wait` without the local override. The [deployment guide](docs/DEPLOYMENT.md) covers Neon setup, the optional local Vite and Swagger ports, and the single-image Render option.

### AI modes

Use `LLM_PROVIDER=mock` and `LLM_FALLBACK=none` for the scripted, credential-free path. To ask new questions, set `LLM_PROVIDER=gemini`, `GEMINI_API_KEY`, and `LLM_MODEL` in the backend environment. The optional OpenRouter fallback also needs its own key and model. See the [AI integration guide](docs/AI_INTEGRATION.md).

## API examples

Check readiness and fetch a CSRF token through Nginx:

```sh
base=http://127.0.0.1:5173
curl -fsS "$base/actuator/health/readiness"
curl -fsS -c cookies.txt "$base/api/v1/auth/csrf"
```

Register and sign in using that cookie jar, the JSON response's masked token in `X-XSRF-TOKEN`, and the request formats in the [API contract](docs/API_CONTRACT.md). With the access token from login, list conversations:

```sh
curl -fsS -H "Authorization: Bearer $ACCESS_TOKEN" "$base/api/v1/conversations"
```

## Security model

The server stores hashed passwords and rotating refresh-token hashes. Refresh uses an HttpOnly cookie with CSRF protection, and protected requests use short-lived access tokens. Conversation routes enforce ownership, versions, and idempotency. The model proposes intent and SQL; Java resolves semantics and validates the SQL AST before execution. Queries use bound parameters, read-only transactions, a restricted PostgreSQL role, and row and time limits. See [security design](docs/SECURITY_DESIGN.md).

## Portfolio demo

| Screenshot placeholder | What to capture |
|---|---|
| Workspace and clarification | A question, the focused clarification prompt, and selectable options |
| Query result | A successful synthetic result with the SQL and assumptions visible |
| Schema and Business Glossary | An approved view and the definition of a business metric |

Use the [demo guide](docs/DEMO_GUIDE.md) for the walkthrough and `./scripts/demo.sh` for the deterministic test replay.

## Measured evaluation

The committed mock benchmark ran **200 labelled cases per arm** and compared actual PostgreSQL results with reference queries. These are scripted harness measurements. Live model quality was not measured.

| Pipeline | Execution accuracy | Valid SQL rate | LLM gateway calls |
|---|---:|---:|---:|
| Direct baseline | 19.41% | 98.00% | 200 |
| Clarification pipeline | 6.47% | 100.00% | 281 |

See the [JSON report](evaluation/results/deterministic-mock-benchmark-report.json), [CSV report](evaluation/results/deterministic-mock-benchmark-report.csv), and [methodology](evaluation/README.md). Fixed mock outputs and a small fixture limit generalization.

## Verification and limitations

- Backend from `backend/` with Java 21 and Docker: `./mvnw clean verify`. Enable the real-browser mock journey with `-Devaluation.browser=true` after installing frontend dependencies and Chromium.
- Frontend from `frontend/` with Node 24: `npm ci`, `npm run format:check`, `npm run lint`, `npm run typecheck`, `npm test`, and `npm run build`. Install Chromium with `npx playwright install chromium` and run `npm run test:e2e -- workspace.spec.ts`.
- Image smoke from the root: `docker build -t querysense-combined:local .` followed by `./scripts/smoke-compose.sh querysense-combined:local`.

The app covers a bounded set of analytics operations on synthetic data. Mock prompts are scripted. The tour is remembered per browser, and the workspace restores the conversation transcript on reload. Hosted deployment and CI status are tracked in the [verification log](docs/PROGRESS.md).
