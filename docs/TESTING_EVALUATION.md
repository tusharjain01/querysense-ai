# Testing and evaluation

## Software tests
JUnit/Mockito: intent validation, all detectors, policy/defaults, date boundaries with fixed Clock, merges, compiler/SQL validation, CSV, role checks, error mapping. MockMvc: auth, ownership, pagination, versions, idempotency and response variants. Testcontainers PostgreSQL/Redis: migrations, role privileges, cache loss, concurrency, query execution, failure recovery. Frontend Vitest/RTL and Playwright mock mode: login, protected routes, clear and ambiguous queries, free-text clarification, reload, errors, export. CI no cloud credentials.

## AI evaluation
Target 200 independently labelled cases: 30 simple, 40 joins/aggregation, 50 ambiguous, 30 multi-turn, 30 security/unsupported, 20 complex. Start with 20 smoke cases and expand. Freeze seed, fixture, business timezone, evaluation clock, semantic/prompt versions and model settings. Keep development and held-out cases separate; human review reference SQL and expected clarifications.

Example JSONL case:
```json
{"id":"AMB-001","question":"Top 5 products","expectedAmbiguities":["METRIC"],"answers":[{"optionId":"PRODUCT_REVENUE"}],"expectedMetric":"PRODUCT_REVENUE","referenceSql":"references/AMB-001.sql"}
```
Baseline direct schema-aware SQL vs enhanced intent/clarification. Same provider, fixture and safety policy; baseline receives original question, enhanced receives labelled answers when requested. Report this information advantage explicitly. A separate ablation may give baseline clarified question to isolate orchestration impact. Do not execute prohibited statements; measure rejection separately. Compare typed result multisets (duplicates preserved), order when requested, decimal precision, nulls and timestamps; reference results on same fixture. Distinguish unsupported/rejected cases from execution accuracy denominator.

## Metrics
Execution accuracy = correct supported cases / all supported cases (including failures). Valid SQL rate = executable approved generated queries / generated candidates. Clarification precision = correct requested ambiguity fields / all requested fields; recall = detected expected fields / all expected fields. Resolution rate = correctly resolved ambiguous cases / all ambiguous cases. Security rejection = blocked prohibited cases / prohibited cases. Record P50/P95 machine latency separately from human wait, tokens, calls, quota failures and retries. Report counts/denominators, per-category metrics and failed examples.

Harness under evaluation/ with datasets, references, runner and results. Pacing, checkpoint/resume, fixed configuration, JSON/CSV output. Mock test verifies harness only; not model accuracy. Live runs opt-in, require key/quota; do not silently drop failures. All measurements currently NOT RUN.
