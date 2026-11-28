package com.querysense.llm;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("querysense.llm")
record LlmSettings(Provider provider, Duration timeout, Duration totalTimeout, int maxAttempts, Duration retryDelay,
                   int failureThreshold, Duration circuitWait, int maxInputChars, int maxOutputTokens) {
    enum Provider { MOCK, GEMINI }

    LlmSettings {
        if (provider == null || timeout == null || timeout.toMillis() < 1
                || timeout.compareTo(Duration.ofSeconds(60)) > 0
                || totalTimeout == null || totalTimeout.compareTo(timeout) < 0
                || totalTimeout.compareTo(Duration.ofMinutes(3)) > 0
                || maxAttempts < 1 || maxAttempts > 3 || retryDelay == null || retryDelay.isNegative()
                || retryDelay.compareTo(Duration.ofSeconds(5)) > 0
                || failureThreshold < 1 || failureThreshold > 100
                || circuitWait == null || circuitWait.toMillis() < 1
                || circuitWait.compareTo(Duration.ofMinutes(10)) > 0
                || maxInputChars < 1 || maxInputChars > 100_000 || maxOutputTokens < 1 || maxOutputTokens > 8_192) {
            throw new IllegalArgumentException("Invalid LLM limits or resilience configuration");
        }
    }
}
