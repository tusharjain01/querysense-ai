package com.querysense.llm;

public interface LlmGateway {
    LlmResult<String> generateText(LlmRequest request);

    <T> LlmResult<T> generateStructured(LlmRequest request, Class<T> type);
}
