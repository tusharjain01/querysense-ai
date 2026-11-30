package com.querysense.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.validation.Validation;
import jakarta.validation.constraints.NotBlank;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static com.querysense.llm.LlmException.Reason.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OpenRouterFailoverTest {
    record Check(@NotBlank String status) {}

    @Test
    void fallsBackOnRateLimitAndValidatesTheOpenRouterResponse() throws Exception {
        var calls = new AtomicInteger();
        var body = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                int call = calls.incrementAndGet();
                body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                String payload = """
                        {"choices":[{"finish_reason":"stop","message":{"content":"{\\"status\\":\\"OK\\"}"}}],
                         "usage":{"prompt_tokens":3,"completion_tokens":2,"total_tokens":5}}
                        """;
                byte[] response = (call == 2 ? payload.replace("\"stop\"", "\"length\"") : payload)
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        var mapper = new ObjectMapper();
        var settings = settings();
        var primary = mock(LlmProvider.class);
        when(primary.name()).thenReturn("gemini");
        when(primary.complete(any(), anyString(), anyString(), anyBoolean()))
                .thenThrow(new LlmException(RATE_LIMITED), new LlmException(INVALID_RESPONSE),
                        new LlmException(TRUNCATED_RESPONSE));
        try (var validator = Validation.buildDefaultValidatorFactory();
             var openrouter = new OpenRouterLlmProvider(mapper, URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                     "synthetic-key", "synthetic-model", settings.timeout(), 128)) {
            var meters = new SimpleMeterRegistry();
            var gateway = new DefaultLlmGateway(primary, settings, mapper, validator.getValidator(),
                    LlmConfiguration.circuitBreaker(settings), meters,
                    new DefaultLlmGateway.Fallback(openrouter, LlmConfiguration.circuitBreaker(settings)));
            var request = new LlmRequest(LlmRequest.Template.PROVIDER_CHECK_V1, "synthetic check");

            var result = gateway.generateStructured(request, Check.class);
            assertThat(result.provider()).isEqualTo("openrouter");
            assertThat(result.value()).isEqualTo(new Check("OK"));
            assertThat(result.usage().totalTokens()).isEqualTo(5);
            var sent = mapper.readTree(body.get());
            assertThat(sent.path("response_format").path("type").asText()).isEqualTo("json_object");
            assertThat(sent.path("provider").path("require_parameters").asBoolean()).isTrue();
            assertThat(sent.path("messages").path(1).path("content").asText()).isEqualTo("synthetic check");
            assertThat(meters.get("querysense.llm.failover").tag("reason", "RATE_LIMITED").counter().count())
                    .isEqualTo(1);

            assertThatExceptionOfType(LlmException.class).isThrownBy(() -> gateway.generateStructured(request, Check.class))
                    .satisfies(error -> assertThat(error.reason()).isEqualTo(INVALID_RESPONSE));
            assertThat(calls.get()).isEqualTo(1);

            assertThatExceptionOfType(LlmException.class).isThrownBy(() -> gateway.generateStructured(request, Check.class))
                    .satisfies(error -> assertThat(error.reason()).isEqualTo(TRUNCATED_RESPONSE));
            assertThat(calls.get()).isEqualTo(2);
            verify(primary, times(3)).complete(any(), anyString(), anyString(), anyBoolean());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void skipsOpenPrimaryAndMakesAtMostOneFallbackAttempt() {
        var settings = settings();
        var primary = mock(LlmProvider.class);
        var fallback = mock(LlmProvider.class);
        when(primary.name()).thenReturn("gemini");
        when(fallback.name()).thenReturn("openrouter");
        when(fallback.complete(any(), anyString(), anyString(), anyBoolean()))
                .thenThrow(new LlmException(UNAVAILABLE));
        var primaryBreaker = LlmConfiguration.circuitBreaker(settings);
        primaryBreaker.transitionToOpenState();
        try (var validator = Validation.buildDefaultValidatorFactory()) {
            var gateway = new DefaultLlmGateway(primary, settings, new ObjectMapper(), validator.getValidator(),
                    primaryBreaker, new SimpleMeterRegistry(),
                    new DefaultLlmGateway.Fallback(fallback, LlmConfiguration.circuitBreaker(settings)));
            assertThatExceptionOfType(LlmException.class).isThrownBy(() -> gateway.generateText(
                    new LlmRequest(LlmRequest.Template.PROVIDER_CHECK_V1, "synthetic check")))
                    .satisfies(error -> assertThat(error.reason()).isEqualTo(UNAVAILABLE));
            verify(primary, never()).complete(any(), anyString(), anyString(), anyBoolean());
            verify(fallback).complete(any(), anyString(), anyString(), anyBoolean());
        }
    }

    private static LlmSettings settings() {
        return new LlmSettings(LlmSettings.Provider.GEMINI, Duration.ofSeconds(2), Duration.ofSeconds(5),
                2, Duration.ZERO, 4, Duration.ofSeconds(30), 1_000, 128);
    }
}
