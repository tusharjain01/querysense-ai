package com.querysense.llm;

interface LlmProvider {
    String name();

    LlmResult<String> complete(LlmRequest.Template template, String instructions, String userInput, boolean structured);
}
