package com.querysense.llm;

import java.util.Objects;

public record LlmRequest(Template template, String userInput) {
    public LlmRequest {
        Objects.requireNonNull(template);
        Objects.requireNonNull(userInput);
    }

    @Override
    public String toString() {
        return "LlmRequest[template=" + template + ", input redacted]";
    }

    public enum Template {
        PROVIDER_CHECK_V1("provider-check-v1");

        private final String resourceName;

        Template(String resourceName) {
            this.resourceName = resourceName;
        }

        String resourceName() {
            return resourceName;
        }
    }
}
