# Project requirements

## Objective
QuerySense AI enables nontechnical users to query a synthetic e-commerce database using natural language. It asks meaningful clarification questions rather than guessing, preserves context, produces inspectable SQL and returns safe analytics results.

## Scope
MVP: registration/login, conversation creation/history, structured intent, hybrid clarification, schema-grounded SQL, secure read-only execution, results table/chart, SQL preview, assumptions, CSV export, Docker demo and automated evaluation. One PostgreSQL analytics domain, one configurable cloud provider and deterministic mock mode. No arbitrary database connections, autonomous agents, Kafka, Kubernetes, multi-tenancy or vector search in MVP.

## User stories and acceptance
| ID | Story | Acceptance |
|---|---|---|
| F01 | Register/login | Invalid inputs rejected; passwords hashed; refresh and logout work |
| F02 | Start chat | Conversation belongs to authenticated user; persists after reload |
| F03 | Ask clear question | Correct result on fixture; SQL and assumptions shown |
| F04 | Ask ambiguous question | Focused options; no SQL executed while unresolved |
| F05 | Answer clarification | Stable option resolves without LLM call; unrelated fields retained |
| F06 | Refine previous question | “Top 10 instead” changes limit only |
| F07 | Unsupported question | Explain supported domain; no SQL execution |
| F08 | Inspect results | Table always available; chart only when compatible; copy SQL |
| F09 | Export | Authorized bounded snapshot; safe CSV |
| F10 | View history/schema | Paginated owned history; approved metadata only |
| F11 | Provider failure | Bounded retry; actionable error; no invented results |
| F12 | Unsafe query | Block before execution; database privileges independently restrict access |

## Nonfunctional targets (not measurements)
100 returned rows, 5s DB statement timeout, 30s provider-call timeout, one repair attempt, four clarification rounds, 30-minute Redis cache TTL, five analytics connections. Explicit end-to-end deadline (e.g. 75s), configurable. Accessible keyboard navigation, responsive UI, deterministic offline CI, correlation IDs and redacted logs. Use INR and Asia/Kolkata business timezone by default; store UTC timestamps. Synthetic dataset only.

## Release gate
Demonstrate clear query, metric ambiguity, multiple clarification rounds, follow-up, unsupported input and unsafe output rejection. Builds/tests must run; live AI benchmark may remain unmeasured if quota unavailable. Document limitations rather than claiming production security.
