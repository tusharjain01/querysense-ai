package com.querysense.llm;

public final class LlmException extends RuntimeException {
    public enum Reason {
        RATE_LIMITED("The model provider is temporarily rate limited."),
        TIMEOUT("The model provider request timed out."),
        UNAVAILABLE("The model provider is temporarily unavailable."),
        MISCONFIGURED("The model provider configuration was rejected."),
        REJECTED("The model provider rejected the request."),
        TRUNCATED_RESPONSE("The model response exceeded its output budget."),
        INVALID_RESPONSE("The model response did not match the expected format."),
        CIRCUIT_OPEN("The model provider is temporarily paused.");

        private final String message;

        Reason(String message) {
            this.message = message;
        }
    }

    private final Reason reason;

    public LlmException(Reason reason) {
        super(reason.message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }

    boolean retryable() {
        return reason == Reason.TIMEOUT || reason == Reason.UNAVAILABLE;
    }
}
