# Portfolio demo guide

Start mock mode using documented Docker command; show mock label. Optionally switch to confirmed free cloud model for live demo. All data synthetic. Use fixed demo anchor date or select periods with available data.

1. Register/login and open new chat.
2. “Total revenue last month” -> result/table/SQL/assumptions.
3. “Best products recently” -> metric question; select revenue; period question; select previous month. Show no query executed before resolution.
4. “Now top 10 only in Delhi” -> retains metric/time, changes limit/city.
5. Reload conversation, view snapshot, export CSV and inspect schema glossary.
6. “Employee salaries” -> unsupported; no execution.
7. Demonstrate rejected prohibited SQL using controlled mocked provider test, not production data.
8. Show actual test report and benchmark methodology; if live not run, state so.

Interview talking points: modular monolith trade-off; Strategy for detectors; structured intent before SQL; grain and join fan-out; JPA vs JDBC; Redis cache vs durable source; optimistic locking/idempotency; AST and DB least privilege; free-tier quotas and mock CI. Explain why security controls cannot rely on prompts. Resume bullets should describe only implemented features and measured results. No fabricated accuracy or screenshots.
