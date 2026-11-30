package com.querysense.common.web;

import com.querysense.llm.LlmException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

public enum ErrorCode {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "The request is invalid."),
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "Authentication is required."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "The credentials are invalid."),
    CSRF_INVALID(HttpStatus.FORBIDDEN, "The request security token is missing or invalid."),
    ACCOUNT_EXISTS(HttpStatus.CONFLICT, "An account already exists for this email address."),
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "Access is denied."),
    CORS_DENIED(HttpStatus.FORBIDDEN, "The cross-origin request is not allowed."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "The requested resource was not found."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "The HTTP method is not allowed."),
    NOT_ACCEPTABLE(HttpStatus.NOT_ACCEPTABLE, "The requested response format is not available."),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "The request media type is not supported."),
    SESSION_VERSION_CONFLICT(HttpStatus.CONFLICT, "Conversation changed; refresh and try again."),
    PROCESSING(HttpStatus.CONFLICT, "The request is already being processed."),
    IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "The request identifier has already been used."),
    INVALID_INTENT(HttpStatus.UNPROCESSABLE_ENTITY, "The query intent is invalid."),
    SQL_POLICY_VIOLATION(HttpStatus.FORBIDDEN, "The query is outside the allowed SQL policy."),
    RATE_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "Too many requests."),
    PROVIDER_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "The AI provider is temporarily rate limited."),
    LLM_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "The AI provider is temporarily unavailable."),
    DATABASE_EXECUTION_FAILED(HttpStatus.SERVICE_UNAVAILABLE, "The database operation could not be completed."),
    QUERY_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "The database query timed out."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred."),
    HTTP_ERROR(HttpStatus.BAD_REQUEST, "The request could not be completed.");

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus status() {
        return status;
    }

    public String message() {
        return message;
    }

    public static ErrorCode fromLlmFailure(LlmException exception) {
        return switch (exception.reason()) {
            case RATE_LIMITED -> PROVIDER_RATE_LIMITED;
            case TIMEOUT, UNAVAILABLE, CIRCUIT_OPEN, MISCONFIGURED, TRUNCATED_RESPONSE -> LLM_UNAVAILABLE;
            case INVALID_RESPONSE, REJECTED -> INVALID_INTENT;
        };
    }

    static ErrorCode fromStatus(HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> INVALID_REQUEST;
            case 401 -> UNAUTHENTICATED;
            case 403 -> ACCESS_DENIED;
            case 404 -> NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 406 -> NOT_ACCEPTABLE;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            case 429 -> RATE_LIMIT_EXCEEDED;
            default -> status.is5xxServerError() ? INTERNAL_ERROR : HTTP_ERROR;
        };
    }
}
