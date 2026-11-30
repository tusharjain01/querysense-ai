package com.querysense.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.errors.ClientException;
import com.google.genai.errors.GenAiIOException;
import com.google.genai.errors.ServerException;
import com.google.genai.types.GenerateContentResponseUsageMetadata;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.NotBlank;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.google.genai.metadata.GoogleGenAiUsage;

import static com.querysense.llm.LlmException.Reason.*;
import static com.querysense.llm.LlmRequest.Template.PROVIDER_CHECK_V1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class LlmGatewayTest {
    private static final ValidatorFactory VALIDATION = Validation.buildDefaultValidatorFactory();
    private static final LlmRequest REQUEST = new LlmRequest(PROVIDER_CHECK_V1, "synthetic-private-input");
    private static final String CONFIGURED_MODEL = "configured-test-model";

    record Check(@NotBlank String status) {}

    @AfterAll
    static void closeValidator() {
        VALIDATION.close();
    }

    @Test
    void mockIsDeterministicAndContainsNoInputOrFabricatedUsage() {
        var gateway = gateway(new MockLlmProvider(), settings(2, 4), new SimpleMeterRegistry());
        var first = gateway.generateText(REQUEST);
        assertThat(first).isEqualTo(gateway.generateText(new LlmRequest(PROVIDER_CHECK_V1, "different input")));
        assertThat(first.value()).isEqualTo("OK");
        assertThat(first.usage()).isEqualTo(LlmResult.Usage.UNKNOWN);
        assertThat(gateway.generateStructured(REQUEST, Check.class).value()).isEqualTo(new Check("OK"));
        assertThat(REQUEST.toString()).doesNotContain(REQUEST.userInput());
    }

    @Test
    void keepsUserInputSeparateAndRecordsOnlyProviderReportedUsage() {
        ChatModel chat = mock(ChatModel.class);
        var usage = GenerateContentResponseUsageMetadata.builder().promptTokenCount(12).totalTokenCount(15).build();
        when(chat.call(any(Prompt.class))).thenReturn(response("{\"status\":\"OK\"}", "STOP", usage));
        var meters = new SimpleMeterRegistry();
        var gateway = gateway(gemini(chat), settings(1, 4), meters);
        var result = gateway.generateStructured(REQUEST, Check.class);

        assertThat(result.value()).isEqualTo(new Check("OK"));
        assertThat(result.model()).isEqualTo(CONFIGURED_MODEL);
        assertThat(result.usage()).isEqualTo(new LlmResult.Usage(12, null, 15));
        var captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chat).call(captor.capture());
        var prompt = captor.getValue();
        assertThat(prompt.getInstructions()).extracting(message -> message.getMessageType())
                .containsExactly(MessageType.SYSTEM, MessageType.USER);
        assertThat(prompt.getInstructions().getFirst().getText())
                .contains("synthetic provider connectivity", "JSON Schema").doesNotContain(REQUEST.userInput());
        assertThat(prompt.getInstructions().getLast().getText()).isEqualTo(REQUEST.userInput());
        var options = (GoogleGenAiChatOptions) prompt.getOptions();
        assertThat(options.getModel()).isEqualTo(CONFIGURED_MODEL);
        assertThat(options.getResponseMimeType()).isEqualTo("application/json");
        assertThat(options.getInternalToolExecutionEnabled()).isFalse();
        assertThat(options.getMaxOutputTokens()).isEqualTo(128);
        assertThat(meters.get("querysense.llm.tokens").tags("provider", "gemini", "direction", "input")
                .counter().count()).isEqualTo(12);
        assertThat(meters.find("querysense.llm.tokens").tag("direction", "output").counter()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", "{\"status\":\"\"}", "{\"status\":\"OK\",\"new\":true}",
            "{\"status\":\"OK\"}{}", "{\"status\":\"OK\",\"status\":\"KO\"}", "{\"status\":123}", "null"})
    void rejectsUnsafeStructuredOutputWithoutRetry(String output) {
        ChatModel chat = mock(ChatModel.class);
        when(chat.call(any(Prompt.class))).thenReturn(response(output, "STOP", null));

        assertFailure(gateway(gemini(chat), settings(3, 4), new SimpleMeterRegistry()), INVALID_RESPONSE, true);
        verify(chat).call(any(Prompt.class));
    }

    @Test
    void rejectsTruncatedResponses() {
        ChatModel chat = mock(ChatModel.class);
        when(chat.call(any(Prompt.class))).thenReturn(response("partial", "MAX_TOKENS", null));

        assertFailure(gateway(gemini(chat), settings(3, 4), new SimpleMeterRegistry()), TRUNCATED_RESPONSE, false);
        verify(chat).call(any(Prompt.class));
    }

    @Test
    void retriesOnlyTransientFailuresAndStopsAtTheAttemptLimit() {
        ChatModel chat = mock(ChatModel.class);
        when(chat.call(any(Prompt.class))).thenThrow(new ServerException(503, "unavailable", "private failure"));
        var meters = new SimpleMeterRegistry();
        assertFailure(gateway(gemini(chat), settings(2, 4), meters), UNAVAILABLE, false);

        verify(chat, times(2)).call(any(Prompt.class));
        assertThat(meters.get("querysense.llm.provider.attempt").tag("outcome", "UNAVAILABLE").timer().count())
                .isEqualTo(2);
    }

    @Test
    void recoversFromOneTransientFailureAndMapsTimeout() {
        ChatModel chat = mock(ChatModel.class);
        when(chat.call(any(Prompt.class)))
                .thenThrow(new GenAiIOException("private detail", new SocketTimeoutException()))
                .thenReturn(response("OK", "STOP", null));
        var meters = new SimpleMeterRegistry();
        assertThat(gateway(gemini(chat), settings(2, 4), meters).generateText(REQUEST).value()).isEqualTo("OK");
        assertThat(meters.get("querysense.llm.provider.attempt").tag("outcome", "TIMEOUT").timer().count())
                .isEqualTo(1);
    }

    @Test
    void doesNotRetryThrottlingOrInvalidCredentials() {
        ChatModel chat = mock(ChatModel.class);
        when(chat.call(any(Prompt.class)))
                .thenThrow(new ClientException(429, "rate limited", "private retry detail"))
                .thenThrow(new ClientException(401, "unauthorized", "private key"));
        var gateway = gateway(gemini(chat), settings(3, 4), new SimpleMeterRegistry());

        assertFailure(gateway, RATE_LIMITED, false);
        assertFailure(gateway, MISCONFIGURED, false);
        verify(chat, times(2)).call(any(Prompt.class));
    }

    @Test
    void skipsRetryWhenTheRemainingBudgetCannotFitAnotherAttempt() {
        ChatModel chat = mock(ChatModel.class);
        when(chat.call(any(Prompt.class))).thenThrow(new ServerException(503, "unavailable", "private failure"));
        var settings = new LlmSettings(LlmSettings.Provider.GEMINI, Duration.ofSeconds(1), Duration.ofSeconds(1),
                3, Duration.ofMillis(1), 4, Duration.ofSeconds(30), 1_000, 128);

        assertFailure(gateway(gemini(chat), settings, new SimpleMeterRegistry()), UNAVAILABLE, false);
        verify(chat).call(any(Prompt.class));
    }

    @Test
    void opensCircuitAndPreventsAnotherProviderCall() {
        ChatModel chat = mock(ChatModel.class);
        when(chat.call(any(Prompt.class))).thenThrow(new ServerException(503, "unavailable", "private failure"));
        var meters = new SimpleMeterRegistry();
        var gateway = gateway(gemini(chat), settings(1, 2), meters);

        assertFailure(gateway, UNAVAILABLE, false);
        assertFailure(gateway, UNAVAILABLE, false);
        assertFailure(gateway, CIRCUIT_OPEN, false);
        verify(chat, times(2)).call(any(Prompt.class));
        assertThat(meters.get("querysense.llm.calls.blocked").counter().count()).isEqualTo(1);
    }

    @Test
    void nonRetryableResponseBreaksTheTransientFailureStreak() {
        ChatModel chat = mock(ChatModel.class);
        var outage = new ServerException(503, "unavailable", "private failure");
        when(chat.call(any(Prompt.class)))
                .thenThrow(outage, new ClientException(429, "rate limited", "private detail"), outage)
                .thenReturn(response("OK", "STOP", null));
        var gateway = gateway(gemini(chat), settings(1, 2), new SimpleMeterRegistry());

        assertFailure(gateway, UNAVAILABLE, false);
        assertFailure(gateway, RATE_LIMITED, false);
        assertFailure(gateway, UNAVAILABLE, false);
        assertThat(gateway.generateText(REQUEST).value()).isEqualTo("OK");
    }

    @Test
    void rateLimitedHalfOpenProbeClosesTheOutageCircuitAndPropagatesRateLimit() {
        ChatModel chat = mock(ChatModel.class);
        when(chat.call(any(Prompt.class)))
                .thenThrow(new ServerException(503, "unavailable", "private failure"))
                .thenThrow(new ClientException(429, "rate limited", "private detail"));
        var settings = settings(1, 1);
        var breaker = LlmConfiguration.circuitBreaker(settings);
        var gateway = new DefaultLlmGateway(gemini(chat), settings, new ObjectMapper(),
                VALIDATION.getValidator(), breaker, new SimpleMeterRegistry());

        assertFailure(gateway, UNAVAILABLE, false);
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        breaker.transitionToHalfOpenState();
        assertFailure(gateway, RATE_LIMITED, false);
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void recordsUnexpectedAdapterExceptionsAsFailedAttempts() {
        LlmProvider provider = mock(LlmProvider.class);
        when(provider.name()).thenReturn("mock");
        when(provider.complete(any(), any(), any(), anyBoolean())).thenThrow(new IllegalStateException());
        var meters = new SimpleMeterRegistry();
        var gateway = gateway(provider, settings(1, 4), meters);

        assertThatExceptionOfType(IllegalStateException.class).isThrownBy(() -> gateway.generateText(REQUEST));
        assertThat(meters.get("querysense.llm.provider.attempt").tag("outcome", "unexpected_error").timer().count())
                .isEqualTo(1);
        assertThat(meters.find("querysense.llm.provider.attempt").tag("outcome", "success").timer()).isNull();
    }

    @Test
    void stripsMarkdownFencesFromStructuredJson() {
        ChatModel chat = mock(ChatModel.class);
        when(chat.call(any(Prompt.class)))
                .thenReturn(response("```json\n{\"status\":\"ok\"}\n```", "STOP", null))
                .thenReturn(response("{\"status\":\"ok\"}\n```", "STOP", null))
                .thenReturn(response("{\"status\":\"ok\"}\n``", "STOP", null))
                .thenReturn(response("{\"status\":\"ok\"}\n```\nNote: done", "STOP", null));
        var gateway = gateway(gemini(chat), settings(1, 4), new SimpleMeterRegistry());

        assertThat(gateway.generateStructured(REQUEST, Check.class).value().status()).isEqualTo("ok");
        assertThat(gateway.generateStructured(REQUEST, Check.class).value().status()).isEqualTo("ok");
        assertThat(gateway.generateStructured(REQUEST, Check.class).value().status()).isEqualTo("ok");
        assertThat(gateway.generateStructured(REQUEST, Check.class).value().status()).isEqualTo("ok");
    }

    private static void assertFailure(LlmGateway gateway, LlmException.Reason reason, boolean structured) {
        assertThatExceptionOfType(LlmException.class).isThrownBy(() -> {
            if (structured) {
                gateway.generateStructured(REQUEST, Check.class);
            } else {
                gateway.generateText(REQUEST);
            }
        }).satisfies(exception -> {
            assertThat(exception.reason()).isEqualTo(reason);
            assertThat(exception.getCause()).isNull();
            assertThat(exception.getMessage()).doesNotContain("private", REQUEST.userInput());
        });
    }

    private static GeminiLlmProvider gemini(ChatModel chat) {
        return new GeminiLlmProvider(chat, CONFIGURED_MODEL, 128);
    }

    private static DefaultLlmGateway gateway(LlmProvider provider, LlmSettings settings, SimpleMeterRegistry meters) {
        return new DefaultLlmGateway(provider, settings, new ObjectMapper(), VALIDATION.getValidator(),
                LlmConfiguration.circuitBreaker(settings), meters);
    }

    private static LlmSettings settings(int attempts, int threshold) {
        return new LlmSettings(LlmSettings.Provider.GEMINI, Duration.ofSeconds(1), Duration.ofSeconds(5),
                attempts, Duration.ZERO,
                threshold, Duration.ofSeconds(30), 1_000, 128);
    }

    private static ChatResponse response(String text, String finish, GenerateContentResponseUsageMetadata usage) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text),
                ChatGenerationMetadata.builder().finishReason(finish).build())),
                ChatResponseMetadata.builder().usage(GoogleGenAiUsage.from(usage)).build());
    }
}
