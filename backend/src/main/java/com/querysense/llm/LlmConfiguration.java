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
import java.net.URI;
import java.util.List;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.retry.support.RetryTemplate;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(LlmSettings.class)
class LlmConfiguration {
    private static final String KEY_PROPERTY = "spring.ai.google.genai.api-key";
    private static final String MODEL_PROPERTY = "spring.ai.google.genai.chat.options.model";

    @Bean
    @Primary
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
    @Primary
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

    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(name = "querysense.llm.fallback", havingValue = "groq")
    GroqLlmProvider groqLlmProvider(Environment environment, LlmSettings settings, ObjectMapper mapper) {
        if (settings.provider() != LlmSettings.Provider.GEMINI) {
            throw new IllegalArgumentException("Groq fallback requires Gemini as the primary provider");
        }
        return new GroqLlmProvider(mapper, URI.create("https://api.groq.com/openai/v1/chat/completions"),
                required(environment, "querysense.llm.groq-api-key", "GROQ_API_KEY", "LLM_FALLBACK=groq"),
                required(environment, "querysense.llm.groq-model", "GROQ_MODEL", "LLM_FALLBACK=groq"),
                settings.timeout(), settings.maxOutputTokens());
    }

    @Bean
    LlmGateway llmGateway(LlmProvider provider, LlmSettings settings, ObjectMapper mapper,
                          Validator validator, MeterRegistry meters, ObjectProvider<GroqLlmProvider> groq,
                          Environment environment) {
        String configured = environment.getProperty("querysense.llm.fallback", "none");
        if (!configured.equalsIgnoreCase("none") && !configured.equalsIgnoreCase("groq")) {
            throw new IllegalArgumentException("LLM_FALLBACK must be none or groq");
        }
        var secondary = groq.getIfAvailable();
        var fallback = secondary == null ? null : new DefaultLlmGateway.Fallback(secondary, circuitBreaker(settings));
        return new DefaultLlmGateway(provider, settings, mapper, validator, circuitBreaker(settings), meters, fallback);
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
        return required(environment, property, variable, "LLM_PROVIDER=gemini");
    }

    private static String required(Environment environment, String property, String variable, String condition) {
        String value = environment.getProperty(property);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(variable + " is required when " + condition);
        }
        return value.strip();
    }
}
