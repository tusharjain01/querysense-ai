# AI integration

Use Spring AI with a configurable Gemini cloud model; Groq is optional later. Confirm free-tier eligibility and supported model ID in provider console. No hardcoded model IDs. Mock mode default for CI and local demo; clearly label it. Keep API keys server-side. Never send real employer data.

## Gateway
```java
public interface LlmGateway {
    <T> T generateStructured(LlmRequest request, Class<T> type);
    String generateText(LlmRequest request);
}
```
Implement SpringAiLlmGateway and deterministic MockLlmGateway. Use bounded output, timeout, circuit breaker, transient retry (respect Retry-After and total deadline). No retry for invalid credentials or policy rejection. Track tokens when provided; unknown is null, not zero. Model configuration: LLM_PROVIDER=mock|gemini, LLM_MODEL, GEMINI_API_KEY. Verify Spring AI properties for selected version.

## Prompts
Store versioned templates under resources/prompts: intent-extraction, clarification-resolution, sql-generation, sql-repair. Separate trusted instructions/schema from untrusted user text. Only provide relevant approved schema and business definitions; do not send result rows. Prompt injection resistance is not a security boundary.

Intent output: operation (LIST/AGGREGATION/RANKING/COMPARISON/TREND/DISTRIBUTION), entity, metric ID, dimensions, typed filters, timeRange, granularity, sort direction, limit, candidate ambiguities, supported flag. Unresolved fields null. Validate all IDs and combinations against registry. Use Java Clock and timezone for relative date conversion. Structured output is still untrusted; malformed response gets bounded retry or explicit failure.

SQL output: SQL template with named placeholders, parameter names/types, referenced objects, assumptions. Actual values and mandatory metric predicates supplied by backend from verified intent. Prefer canonical query compiler for supported operations; model-generated candidate SQL must conform to canonical plan or be rejected. Do not execute SQL merely because model says it is safe. For recoverable syntax errors allow one sanitized repair then full validation; no security policy repair. Store prompt/model/semantic versions for reproducibility.

## Quota management
Combine intent and ambiguity analysis in one call; option selection requires no LLM call; cache schema metadata; cap request length and tokens; rate limit per user and globally. Optional live evaluations pace requests and checkpoint. Free quotas change; no guarantee of zero cost beyond free limits.

Official references: https://docs.spring.io/spring-ai/reference/ ; https://ai.google.dev/gemini-api/docs/pricing ; https://console.groq.com/docs/rate-limits . Verify during implementation.
