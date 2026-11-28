# Clarification engine

## Algorithm
1. Load owned conversation and prior resolved intent (if refinement).
2. Extract typed intent and semantic candidates using LlmGateway.
3. Validate supported operation/entity/metric/filter/dimensions. Unsupported domain -> UNSUPPORTED_QUERY.
4. Run Spring-managed AmbiguityDetector strategies against intent and registry. Merge model candidates only when supported by glossary. Deduplicate by field and ambiguity type.
5. Prioritize metric/entity/grain, then time/comparison/filter. Ask one consequential question; generate stable option IDs mapped to typed patches. Persist pending question, candidates and version.
6. Option answer resolves directly; free text deterministic match first then bounded model resolution. Validate option belongs to pending question and version. Apply patch only to targeted fields; rerun detectors.
7. If complete, produce ResolvedIntent; record defaults and proceed. If maximum four clarification rounds reached, stop with unsupported/needs-rephrase outcome; no SQL execution.

## Detectors
| Detector | Trigger | Example response |
|---|---|---|
| Metric | ranking without metric, sales with multiple meanings | Revenue, units sold or gross profit? |
| Temporal | recent, lately | Last 7 days, last 30 days or last calendar month? |
| Entity | multiple entity mappings | Customers or cities? |
| Filter | vague threshold | What minimum price? |
| Comparison | missing operands | Which periods or cities? |
| Aggregation | average without grain | Per order or per month? |
| Reference | unresolved pronoun | Which customers? |
| Semantic | candidate business definitions conflict | Which definition do you mean? |

Defaults: limit 10 for ranking, max 100; omitted period means all time for compatible queries; explicitly vague timeframe requires clarification. Do not default consequential business metric. Empty filter means no filter. Last month uses previous calendar month [start,end), computed in Asia/Kolkata then converted to UTC. New independent question resets previous intent; refinement preserves fields. If unclear whether user changed topic, ask.

## Example
User: “Best products recently” -> RANKING/PRODUCT, metric/time unknown. Ask metric; option PRODUCT_REVENUE updates only metric. Ask period; option LAST_30_DAYS resolves period. SQL generation now allowed. Follow-up “Only Delhi, top 5” updates city filter and limit. If user selects stale option, return version conflict and fetch current state. If free text cannot resolve, offer same question with guidance. Never treat unresolved fields as defaults silently.

## Classes
AmbiguityDetector, MetricAmbiguityDetector, TemporalAmbiguityDetector, EntityAmbiguityDetector, FilterAmbiguityDetector, ComparisonAmbiguityDetector, SemanticAmbiguityDetector, ClarificationPolicy, ClarificationEngine, ClarificationResolver, IntentMergeService, ClarificationQuestion, ClarificationOption, ResolvedIntent. Test strategies individually and full multi-turn state. Measure clarification precision/recall and avoid needless questions.
