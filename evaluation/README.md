# QuerySense evaluation

## What is measured

The dataset contains 200 synthetic questions with operation, entity, metric, dimension, support and ambiguity labels. Ambiguous cases have scripted answers. Supported cases have 170 separately specified reference queries. The suite executes every reference query against fixed PostgreSQL fixtures under the restricted analytics role. The fixture clock is 2026-11-29T00:00:00Z and the business timezone is Asia/Kolkata.

- The baseline makes a single structured request for SQL, typed bindings and the minimal intent metadata required by the existing guard.
- The enhanced arm runs production intent extraction, clarification and generation. A scripted answer is used only if the engine asks a question. Each question's field is recorded before the answer is applied.
- Both candidate queries go through the same AST validator, restricted role, read-only transaction, and execution service. Reference SQL is repository-owned and is executed independently using the same restricted role. No user input is interpolated into a reference query.
- The comparator uses column positions and compatible types, preserves nulls and duplicate rows, compares numerics without floating-point rounding, and checks row order only when labelled. Truncated results cannot count as correct.
- The reports show correct executions per evaluated supported case, approved and executable candidates per generated candidate, clarification field precision and recall, resolution rate, rejection rate for unsupported cases, processing latency, and measured gateway calls and token counts when reported by the provider.

## Reproduce

From `backend/` with Java 21 and Docker, run `./mvnw verify`. The deterministic benchmark generates the JSON and CSV under `evaluation/results`. To also start the actual test backend and run Chromium against it, install frontend dependencies and Chromium, then use `./mvnw verify -Devaluation.browser=true`. Local browser fixtures use ephemeral PostgreSQL and Redis and allow cookies over loopback HTTP. The normal frontend `npm run test:e2e` covers the browser journey and provider error recovery with intercepted REST responses.

### Opt-in cloud evaluation

**Live benchmark not measured.** The committed reports are from the scripted mock run. They measure harness behavior and do not establish model quality or a clarification uplift.

Export `GEMINI_API_KEY` and `LLM_MODEL` in the backend shell before running:

```sh
./mvnw verify -Dit.test=EvaluationPipelineIT -Devaluation.live=true \
  -Devaluation.maxRequests=50 -Devaluation.paceMillis=1000
```

The gateway enforces a request budget per invocation and spaces model calls. Its retries are disabled for this evaluation. Completed cases are written incrementally to a JSONL checkpoint keyed by mode, model and dataset. Rerun the same command to resume completed work. If a case is interrupted by quota, both arms stop and that case is retried on the next run. Reports from partial runs score only checkpointed cases, expose each arm's count, and record the quota interruption separately. Live measurement is marked only when a completed case has a measured model call. Set `evaluation.output` to isolate independent runs. Use one process per checkpoint.

## Coverage review and limitations

| Area | Evidence |
|---|---|
| Infrastructure and auth | Boot/MockMvc error, CSRF, token rotation and protected API tests; browser registration and sign-in |
| LLM, schema and intent | Mock provider, loopback transport errors, catalog permissions, structured intent fixtures and time boundaries |
| Clarification and conversations | Every detector, policy and multi-turn paths; real Redis/PostgreSQL tests for cache recovery, ownership, version concurrency, idempotency and transitions |
| SQL generation, validation and execution | Generation and AST unit suites, PostgreSQL role tests, result mapping and query orchestration integration |
| Workspace and insights | Vitest/Testing Library components, mocked browser journeys, and a separate Playwright test through the real application with a deterministic gateway |
| Audit and retention | Audit persistence/failure tests and retention policy tests |

The small fixed fixture and repeated question templates make this a regression benchmark rather than a representative workload. Empty answers and coincidentally equal results can mask semantic errors. The baseline shares the production guard, so the comparison measures two paths under the same constraints. The fixture does not independently certify each business interpretation. Live latency, token consumption and statistical significance remain unmeasured.
