package com.querysense.llm;

import java.util.Objects;

public record LlmRequest(Template template, String userInput, String trustedContext) {
    public LlmRequest(Template template, String userInput) {
        this(template, userInput, "");
    }

    public LlmRequest {
        Objects.requireNonNull(template);
        Objects.requireNonNull(userInput);
        Objects.requireNonNull(trustedContext);
    }

    @Override
    public String toString() {
        return "LlmRequest[template=" + template + ", input redacted]";
    }

    public enum Template {
        EVALUATION_BASELINE_V1("evaluation-baseline-v1"),
        PROVIDER_CHECK_V1("provider-check-v1"),
        INTENT_EXTRACTION_V1("intent-extraction-v1"),
        CLARIFICATION_RESOLUTION_V1("clarification-resolution-v1"),
        SQL_GENERATION_V1("sql-generation-v1");

        private final String resourceName;

        Template(String resourceName) {
            this.resourceName = resourceName;
        }

        String resourceName() {
            return resourceName;
        }
    }
}
