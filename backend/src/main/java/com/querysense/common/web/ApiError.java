package com.querysense.common.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;

public record ApiError(int status, ErrorCode code, String message, String traceId, List<FieldViolation> fieldErrors) {
    public ApiError {
        fieldErrors = List.copyOf(fieldErrors);
    }

    static ApiError of(int status, ErrorCode code, String traceId, List<FieldViolation> fields) {
        return new ApiError(status, code, code.message(), traceId, fields);
    }

    public static ApiError forRequest(ErrorCode code, HttpServletRequest request) {
        return of(code.status().value(), code, RequestCorrelationFilter.traceId(request), List.of());
    }

    public record FieldViolation(String field, String message) {}
}
