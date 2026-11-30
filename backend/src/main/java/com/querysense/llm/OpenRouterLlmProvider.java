package com.querysense.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static com.querysense.llm.LlmException.Reason.*;

final class OpenRouterLlmProvider implements LlmProvider, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(OpenRouterLlmProvider.class);
    private final ObjectMapper mapper;
    private final URI endpoint;
    private final String apiKey;
    private final String model;
    private final Duration timeout;
    private final int maxTokens;
    private final HttpClient client;

    OpenRouterLlmProvider(ObjectMapper mapper, URI endpoint, String apiKey, String model, Duration timeout, int maxTokens) {
        if (apiKey.isEmpty() || apiKey.chars().anyMatch(character -> character < 33 || character > 126)) {
            throw new IllegalArgumentException("OPENROUTER_API_KEY must be a valid bearer token");
        }
        this.mapper = mapper;
        this.endpoint = endpoint;
        this.apiKey = apiKey;
        this.model = model;
        this.timeout = timeout;
        this.maxTokens = maxTokens;
        client = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public String name() {
        return "openrouter";
    }

    @Override
    public LlmResult<String> complete(LlmRequest.Template template, String instructions, String userInput,
                                      boolean structured) {
        var body = mapper.createObjectNode();
        body.put("model", model).put("max_tokens", maxTokens);
        body.set("messages", mapper.valueToTree(List.of(
                Map.of("role", "system", "content", instructions), Map.of("role", "user", "content", userInput))));
        if (structured) {
            body.putObject("response_format").put("type", "json_object");
            body.putObject("provider").put("require_parameters", true);
        }
        var request = HttpRequest.newBuilder(endpoint).timeout(timeout)
                .header("Authorization", "Bearer " + apiKey).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        var pending = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        try {
            var response = pending.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
            if (response.statusCode() != 200) {
                throw new LlmException(reason(response.statusCode()));
            }
            var json = mapper.readTree(response.body());
            if (json == null || !json.isObject()) {
                throw new LlmException(INVALID_RESPONSE);
            }
            var choice = json.path("choices").path(0);
            var output = choice.path("message").path("content");
            String finish = choice.path("finish_reason").asText();
            if (!"stop".equals(finish) || !output.isTextual()) {
                String outcome = switch (finish) {
                    case "length" -> "truncated";
                    case "content_filter" -> "filtered";
                    case "error" -> "upstream_error";
                    default -> "incomplete";
                };
                log.atWarn().addKeyValue("outcome", outcome).log("llm.openrouter.incomplete_response");
                throw new LlmException("length".equals(finish) ? TRUNCATED_RESPONSE : INVALID_RESPONSE);
            }
            var usage = json.path("usage");
            return new LlmResult<>(output.textValue(), name(), model, new LlmResult.Usage(
                    tokens(usage, "prompt_tokens"), tokens(usage, "completion_tokens"), tokens(usage, "total_tokens")));
        } catch (TimeoutException exception) {
            pending.cancel(true);
            throw new LlmException(TIMEOUT);
        } catch (InterruptedException exception) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new LlmException(UNAVAILABLE);
        } catch (ExecutionException exception) {
            throw new LlmException(exception.getCause() instanceof java.net.http.HttpTimeoutException ? TIMEOUT : UNAVAILABLE);
        } catch (JsonProcessingException exception) {
            throw new LlmException(INVALID_RESPONSE);
        }
    }

    private static LlmException.Reason reason(int status) {
        return switch (status) {
            case 401, 402, 403, 404 -> MISCONFIGURED;
            case 408, 504 -> TIMEOUT;
            case 429 -> RATE_LIMITED;
            case 500, 502, 503 -> UNAVAILABLE;
            default -> REJECTED;
        };
    }

    private static Integer tokens(JsonNode usage, String name) {
        var value = usage.path(name);
        return value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 0 ? value.intValue() : null;
    }

    @Override
    public void close() {
        client.shutdownNow();
    }
}
