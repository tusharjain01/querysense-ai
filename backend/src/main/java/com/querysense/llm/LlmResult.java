package com.querysense.llm;

public record LlmResult<T>(T value, String provider, String model, Usage usage) {
    public record Usage(Integer inputTokens, Integer outputTokens, Integer totalTokens) {
        static final Usage UNKNOWN = new Usage(null, null, null);
    }

    <R> LlmResult<R> withValue(R replacement) {
        return new LlmResult<>(replacement, provider, model, usage);
    }

    @Override
    public String toString() {
        return "LlmResult[provider=" + provider + ", output redacted]";
    }
}
