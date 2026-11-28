package com.querysense.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import jakarta.validation.Validator;
import java.util.List;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.retry.support.RetryTemplate;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(LlmSettings.class)
class LlmConfiguration {
    private static final String KEY_PROPERTY = "spring.ai.google.genai.api-key";
    private static final String MODEL_PROPERTY = "spring.ai.google.genai.chat.options.model";

    @Bean
    @ConditionalOnProperty(name = "querysense.llm.provider", havingValue = "mock", matchIfMissing = true)
    LlmProvider mockLlmProvider() {
        return new MockLlmProvider();
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(name = "querysense.llm.provider", havingValue = "gemini")
    Client geminiClient(Environment environment, LlmSettings settings) {
        String key = required(environment, KEY_PROPERTY, "GEMINI_API_KEY");
        required(environment, MODEL_PROPERTY, "LLM_MODEL");
        return Client.builder().apiKey(key).vertexAI(false)
                .httpOptions(transportOptions(settings)).build();
    }

    static HttpOptions transportOptions(LlmSettings settings) {
        return HttpOptions.builder().timeout(Math.toIntExact(settings.timeout().toMillis()))
                .retryOptions(HttpRetryOptions.builder().attempts(1).httpStatusCodes(List.of()).build()).build();
    }

    @Bean
    @ConditionalOnProperty(name = "querysense.llm.provider", havingValue = "gemini")
    LlmProvider geminiLlmProvider(Client geminiClient, Environment environment, LlmSettings settings) {
        String model = required(environment, MODEL_PROPERTY, "LLM_MODEL");
        var chat = GoogleGenAiChatModel.builder().genAiClient(geminiClient)
                .defaultOptions(GoogleGenAiChatOptions.builder().model(model).internalToolExecutionEnabled(false).build())
                .retryTemplate(RetryTemplate.builder().maxAttempts(1).build())
                .observationRegistry(ObservationRegistry.NOOP)
                .build();
        return new GeminiLlmProvider(chat, model, settings.maxOutputTokens());
    }

    @Bean
    LlmGateway llmGateway(LlmProvider provider, LlmSettings settings, ObjectMapper mapper,
                          Validator validator, MeterRegistry meters) {
        return new DefaultLlmGateway(provider, settings, mapper, validator, circuitBreaker(settings), meters);
    }

    static CircuitBreaker circuitBreaker(LlmSettings settings) {
        return CircuitBreaker.of("llm-provider", CircuitBreakerConfig.custom()
                .failureRateThreshold(100)
                .slidingWindowSize(settings.failureThreshold())
                .minimumNumberOfCalls(settings.failureThreshold())
                .permittedNumberOfCallsInHalfOpenState(1)
                .waitDurationInOpenState(settings.circuitWait())
                // A non-retryable provider response still confirms transport recovery.
                .recordException(error -> !(error instanceof LlmException failure) || failure.retryable())
                .build());
    }

    private static String required(Environment environment, String property, String variable) {
        String value = environment.getProperty(property);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(variable + " is required when LLM_PROVIDER=gemini");
        }
        return value.strip();
    }
}
