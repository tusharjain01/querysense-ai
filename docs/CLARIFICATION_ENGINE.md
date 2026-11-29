# Clarification engine

Phase 8 is an internal analytics flow. Give `ClarificationService.start` the original question and the validated Phase 7 `IntentAnalysis`. The result contains a partial intent and one question, a completed intent, or a terminal outcome. The service has no HTTP endpoint and performs no SQL generation or execution.

## Decisions

Eight Spring-managed `AmbiguityDetector` strategies contribute metric, temporal, entity, filter, comparison, aggregation, semantic, and contextual-reference findings. Deterministic detectors catch missing required fields and recognizable phrases, while the semantic detector carries forward candidates from intent recognition. The engine deduplicates by field and asks one question in this order: operation, entity, metric, primary period, comparison period, dimension, filter, sort direction, then limit. An incomplete selection that has no supported options for a choice-only field ends as unsupported.

The policy keeps supported choices tied to the approved catalog and checks each option against the current partial intent. Stable IDs use the field and the canonical choice, such as `metric:PRODUCT_REVENUE` or `time_range:LAST_MONTH`. An option is accepted only if it is present on the active question. Choosing an option makes no model call.

The only automatic default is `min(50, INTENT_MAX_RESULTS)` for an otherwise complete listing or ranking with no requested limit. The response includes an assumption with the field, applied value, and explanation. An explicit unresolved limit is asked about. The policy does not guess a metric, period, grouping, filter, or business scope.

## Answers and revalidation

Use `select(state, optionId)` for option buttons or `reply(state, text)` for free text. The engine checks option labels, whole-answer catalog synonyms, integer limits, symbolic periods, explicit date ranges, and canonical filters before calling the model. For example:

- `last month` selects the matching period if available.
- `2026-01-01 to 2026-02-01` means a start-inclusive and end-exclusive date range in the business timezone.
- `customers.city EQ "Pune"` supplies a typed filter. In the canonical syntax, `IN` requires a JSON array and other operators require a scalar. A complementary numeric bound can narrow an existing filter when the bounds do not cross or exclude their shared endpoint.

A free-text submission is limited to 500 characters. When local matching is insufficient, the engine invokes the gateway at most once for that submission, using the versioned clarification prompt and active field. Provider resilience settings still bound transport retries. The structured answer can propose only one change. The engine rejects extra fields, invalid or conflicting changes, and options absent from the question. An accepted patch merges into the existing intent and goes through the Phase 7 validator. Equivalent confirmations preserve the existing filter, including numeric scale differences and reordered or repeated IN values. A rejected patch preserves the prior intent. Model outages, throttling, and timeouts report `PROVIDER_UNAVAILABLE` and also count toward the submission cap.

`CLARIFICATION_MAX_ROUNDS` defaults to four and can be set from one through four. Each submission counts, including invalid and conflicting answers. The final permitted answer can complete the intent. If ambiguity remains, the engine returns `EXHAUSTED`. Only `COMPLETE` exposes a validated intent through `requireCompleteIntent()`.

## Boundaries and verification

Recognized contextual references such as “same period” ask the user to name the referent explicitly. This phase has no conversation history or persisted round state. Callers must carry forward the latest server-generated state. Durable versioning and replay protection belong to the next phase. The mock fallback returns no patch, and real free-text accuracy depends on the configured provider.

Run `./mvnw clean verify` from `backend/` with Java 21 and Docker. Detector and policy tests exercise each strategy and decision. Multi-turn tests cover local and model-assisted answers, conflicts, unsupported requests, preserved fields, and round exhaustion. The PostgreSQL integration suite exercises Spring wiring, the real semantic catalog, and the deterministic gateway.
