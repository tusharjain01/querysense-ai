# AI integration

## Implemented in Phase 5

`LlmGateway` is an internal Java interface. Both methods take an allowlisted, versioned prompt ID and a separate user message. Internal callers can also supply bounded trusted catalog context as system instructions.

```java
LlmResult<String> generateText(LlmRequest request);
<T> LlmResult<T> generateStructured(LlmRequest request, Class<T> type);
```

`LlmResult` contains the output, provider, configured model when applicable, and nullable input, output, and total token counts. A caller requests structured output with a Java record type. Spring AI generates JSON-format instructions from the type. Gemini runs in JSON mode for that call. The gateway separately decodes the response with strict Jackson settings and applies Bean Validation. Use record-component annotations for required values and nested `@Valid` where needed. Syntax and DTO validation do not establish business correctness.

`PromptResources` loads trusted instructions from `backend/src/main/resources/prompts`. The provider emits separate system and user messages. The default `mock` provider loads fixed text and JSON fixtures by prompt ID and never echoes input. Phase 5 ships only the synthetic connectivity template. Mock usage is unknown and stays null.

## Configure Gemini

1. Sign in to Google AI Studio and create or copy a Gemini Developer API key from a project on the Free Tier, if eligible. [Google API key setup](https://ai.google.dev/gemini-api/docs/api-key) · [AI Studio API keys](https://aistudio.google.com/apikey)
2. In AI Studio, confirm that your project can use a currently supported text model with JSON structured output. Copy its exact model ID from the model list. Check Free Tier pricing and quota for that model and account before running the live smoke test. [Google model catalog](https://ai.google.dev/gemini-api/docs/models) · [Gemini pricing](https://ai.google.dev/gemini-api/docs/pricing) · [Rate limits](https://ai.google.dev/gemini-api/docs/rate-limits)
3. Set the following variables in the backend shell or the ignored root `.env`. Keep the key server-side. Use synthetic data with this project.

| Environment variable | Spring property | Default |
|---|---|---|
| `LLM_PROVIDER` | `querysense.llm.provider` | `mock` |
| `GEMINI_API_KEY` | `spring.ai.google.genai.api-key` | Required in `gemini` mode |
| `LLM_MODEL` | `spring.ai.google.genai.chat.options.model` | Required in `gemini` mode |

Set `LLM_PROVIDER=gemini` to select the cloud provider. The project pins Spring AI **1.1.8** on the Spring Boot 3.5 line. The [Spring AI 1.1 Google GenAI reference](https://docs.spring.io/spring-ai/reference/1.1/api/chat/google-genai-chat.html) documents the exact key and model property names above. This project constructs `GoogleGenAiChatModel` explicitly from the integration module so the Google SDK timeout and retry behavior can be configured. A key selects the Gemini Developer API and requires no Vertex project or region settings. [Spring AI 1.1.8 release](https://spring.io/blog/2026/06/12/spring-ai-1-1-8-1-0-9-avaialble-now/)

## Resilience and telemetry

### Optional OpenRouter fallback

Keep `LLM_PROVIDER=gemini` and set `LLM_FALLBACK=openrouter`, `OPENROUTER_API_KEY`, and `OPENROUTER_MODEL` in the backend environment. The configured OpenRouter model must support JSON Object Mode. Keys and model IDs stay server-side. Requests that fall back send their prompt and trusted context to OpenRouter. [OpenRouter API reference](https://openrouter.ai/docs/api/reference/overview) · [JSON mode](https://openrouter.ai/docs/api/reference/parameters#response-format)

The gateway tries OpenRouter once after a Gemini rate limit, timeout, temporary outage, or open circuit, provided a full attempt fits the shared timeout budget. When deciding whether to retry Gemini, the gateway reserves time for the fallback attempt. Each provider has its own circuit breaker and usage metrics. Both responses use the same structured validation. The default `LLM_FALLBACK=none` retains the Gemini-only behavior. Recreate the backend container after changing the environment.

| Variable | Default | Behavior |
|---|---|---|
| `LLM_REQUEST_TIMEOUT` | `PT10S` | SDK HTTP call deadline per attempt |
| `LLM_TOTAL_TIMEOUT` | `PT25S` | Budget across attempts and retry delays. An attempt starts only if its full timeout fits. |
| `LLM_MAX_ATTEMPTS` | `2` | Includes the first attempt. Maximum is 3. |
| `LLM_RETRY_DELAY` | `PT0.25S` | Delay before each eligible retry |
| `LLM_FAILURE_THRESHOLD` | `4` | Opens the circuit after that many consecutive recorded transient failures |
| `LLM_CIRCUIT_WAIT` | `PT30S` | Wait before a single half-open probe |
| `LLM_MAX_INPUT_CHARS` | `8000` | Maximum user message length in Java UTF-16 code units |
| `LLM_MAX_OUTPUT_TOKENS` | `512` | Requested Gemini output token budget |

Spring AI and SDK application-level retries are disabled so the gateway owns the attempt budget. Only temporary transport failures, timeouts and selected upstream 5xx statuses are retried. The Google SDK exception does not expose retry headers. A 429 therefore returns `RATE_LIMITED` immediately. Credential errors, rejected requests and invalid output also fail without retry. Exceptions carry stable reasons and safe messages. Raw SDK errors, prompts, and generated content are excluded from telemetry.

Non-retryable domain errors still reach the caller. They reset a transient failure streak or close a half-open circuit because the provider responded without an outage. An unexpected adapter exception is recorded as a failed attempt.

The gateway records `querysense.llm.provider.attempt` timers by provider and outcome, `querysense.llm.calls.blocked` for open-circuit decisions, and `querysense.llm.tokens` by provider and direction when Google reports a count. Structured validation occurs after the provider call, so a wire-level success can still fail DTO validation. Circuit state and counters are local to each application process.

## Verify

Ordinary `./mvnw clean verify` uses local fixtures and loopback provider servers. Both live checks are opt-in. Export the configured keys and models from the root `.env`, then run these commands from `backend/`.

```sh
RUN_GEMINI_LIVE_TEST=true ./mvnw -Dit.test=GeminiLiveIT verify
RUN_OPENROUTER_LIVE_TEST=true ./mvnw -Dit.test=OpenRouterLiveIT verify
```

Each test sends one synthetic structured request. The Gemini check disables fallback. The OpenRouter check simulates a Gemini rate limit, then uses the real configured OpenRouter model through the production gateway. These checks measure connectivity and structured response handling without exposing a public model endpoint.

To exercise the gross-profit clarification dialogue through the conversation API and PostgreSQL, run one of these opt-in checks. The suite uses synthetic data and a fixed clock. The OpenRouter mode forces a primary rate limit for each AI call.

```sh
./mvnw -Dit.test=EndToEndOrchestrationIT#clarifiesAndExecutesTheExactGrossProfitDialogue -Ddialogue.live=gemini verify
./mvnw -Dit.test=EndToEndOrchestrationIT#clarifiesAndExecutesTheExactGrossProfitDialogue -Ddialogue.live=openrouter verify
```

## Planned consumers

Phase 7 implements the first consumer, structured intent extraction. The deterministic mock fixture reports an unresolved operation. Intent examples and the distinction between malformed, ambiguous, and unsupported output are in the [intent contract](API_CONTRACT.md#structured-query-intent).

SQL output: SQL template with named placeholders, parameter names/types, referenced objects, assumptions. Actual values and mandatory metric predicates supplied by backend from verified intent. Prefer canonical query compiler for supported operations; model-generated candidate SQL must conform to canonical plan or be rejected. Do not execute SQL merely because model says it is safe. For recoverable syntax errors allow one sanitized repair then full validation; no security policy repair. Store prompt/model/semantic versions for reproducibility.

## Quota management
Combine intent and ambiguity analysis in one call; option selection requires no LLM call; cache schema metadata; cap request length and tokens; rate limit per user and globally. Optional live evaluations pace requests and checkpoint. Free quotas change; no guarantee of zero cost beyond free limits.
