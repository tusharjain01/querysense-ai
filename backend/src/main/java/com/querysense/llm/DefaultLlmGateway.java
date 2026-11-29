package com.querysense.llm;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.converter.BeanOutputConverter;

import static com.querysense.llm.LlmException.Reason.CIRCUIT_OPEN;
import static com.querysense.llm.LlmException.Reason.INVALID_RESPONSE;
import static com.querysense.llm.LlmException.Reason.REJECTED;
import static com.querysense.llm.LlmException.Reason.UNAVAILABLE;

final class DefaultLlmGateway implements LlmGateway {
    private static final Logger log = LoggerFactory.getLogger(DefaultLlmGateway.class);
    private static final int MAX_RESPONSE_CHARS = 65_536;
    private static final int MAX_CONTEXT_CHARS = 16_384;
    private final LlmProvider provider;
    private final LlmSettings settings;
    private final PromptResources prompts;
    private final ObjectMapper mapper;
    private final Validator validator;
    private final CircuitBreaker breaker;
    private final MeterRegistry meters;

    DefaultLlmGateway(LlmProvider provider, LlmSettings settings, ObjectMapper mapper,
                      Validator validator, CircuitBreaker breaker, MeterRegistry meters) {
        this.provider = provider;
        this.settings = settings;
        this.prompts = new PromptResources();
        this.mapper = mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS);
        this.mapper.coercionConfigFor(LogicalType.Textual)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        this.validator = validator;
        this.breaker = breaker;
        this.meters = meters;
    }

    @Override
    public LlmResult<String> generateText(LlmRequest request) {
        return generate(request, "", false);
    }

    @Override
    public <T> LlmResult<T> generateStructured(LlmRequest request, Class<T> type) {
        if (type == null || !type.isRecord()) {
            throw new IllegalArgumentException("Structured LLM responses require a Java record DTO");
        }
        String format = new BeanOutputConverter<>(type).getFormat();
        var response = generate(request, "\n\n" + format, true);
        String payload = stripMarkdownFence(response.value());
        try {
            T value = mapper.readerFor(type)
                    .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                            DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                            DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                            DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS,
                            DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                    .readValue(payload);
            if (value == null) {
                log.atWarn().addKeyValue("type", type.getSimpleName()).log("llm.structured.null_value");
                throw new LlmException(INVALID_RESPONSE);
            }
            var violations = validator.validate(value);
            if (!violations.isEmpty()) {
                log.atWarn().addKeyValue("type", type.getSimpleName())
                        .addKeyValue("fields", violations.stream().map(v -> v.getPropertyPath().toString()).toList())
                        .log("llm.structured.validation_failed");
                throw new LlmException(INVALID_RESPONSE);
            }
            return response.withValue(value);
        } catch (JsonProcessingException exception) {
            String raw = response.value();
            var loc = exception.getLocation();
            log.atWarn().addKeyValue("type", type.getSimpleName())
                    .addKeyValue("error", exception.getClass().getSimpleName())
                    .addKeyValue("length", raw == null ? -1 : raw.length())
                    .addKeyValue("line", loc != null ? loc.getLineNr() : -1)
                    .addKeyValue("col", loc != null ? loc.getColumnNr() : -1)
                    .log("llm.structured.json_failed");
            throw new LlmException(INVALID_RESPONSE);
        }
    }

    private LlmResult<String> generate(LlmRequest request, String format, boolean structured) {
        if (request.userInput().length() > settings.maxInputChars()
                || request.trustedContext().length() > MAX_CONTEXT_CHARS) {
            throw new LlmException(REJECTED);
        }
        String instructions = prompts.instructions(request.template()) + "\n\n" + request.trustedContext() + format;
        long deadline = System.nanoTime() + settings.totalTimeout().toNanos();
        for (int attempt = 1; ; attempt++) {
            try {
                return breaker.executeSupplier(() -> call(request, instructions, structured));
            } catch (CallNotPermittedException exception) {
                meters.counter("querysense.llm.calls.blocked", "provider", provider.name()).increment();
                throw new LlmException(CIRCUIT_OPEN);
            } catch (LlmException exception) {
                if (!exception.retryable() || attempt >= settings.maxAttempts() || Thread.currentThread().isInterrupted()) {
                    throw exception;
                }
                long retryBudget = settings.retryDelay().toNanos() + settings.timeout().toNanos();
                if (deadline - System.nanoTime() < retryBudget) {
                    throw exception;
                }
                backoff();
                if (deadline - System.nanoTime() < settings.timeout().toNanos()) {
                    throw exception;
                }
            }
        }
    }

    private LlmResult<String> call(LlmRequest request, String instructions, boolean structured) {
        Timer.Sample sample = Timer.start(meters);
        String outcome = "unexpected_error";
        try {
            var result = provider.complete(request.template(), instructions, request.userInput(), structured);
            countTokens("input", result.usage().inputTokens());
            countTokens("output", result.usage().outputTokens());
            countTokens("total", result.usage().totalTokens());
            if (result.value() == null || result.value().isBlank() || result.value().length() > MAX_RESPONSE_CHARS) {
                throw new LlmException(INVALID_RESPONSE);
            }
            outcome = "success";
            return result;
        } catch (LlmException exception) {
            outcome = exception.reason().name();
            throw exception;
        } finally {
            sample.stop(meters.timer("querysense.llm.provider.attempt", "provider", provider.name(), "outcome", outcome));
        }
    }

    private void countTokens(String direction, Integer tokens) {
        if (tokens != null && tokens >= 0) {
            meters.counter("querysense.llm.tokens", "provider", provider.name(), "direction", direction).increment(tokens);
        }
    }

    private static String stripMarkdownFence(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            if (firstNewline >= 0) {
                trimmed = trimmed.substring(firstNewline + 1).trim();
            }
        }
        int fenceIdx = trimmed.indexOf("\n`");
        if (fenceIdx >= 0) {
            trimmed = trimmed.substring(0, fenceIdx).trim();
        }
        if (trimmed.endsWith("```")) {
            trimmed = trimmed.substring(0, trimmed.length() - 3).trim();
        }
        return trimmed;
    }

    private void backoff() {
        try {
            Thread.sleep(settings.retryDelay());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new LlmException(UNAVAILABLE);
        }
    }
}
