package com.querysense.common.web;

import java.util.List;

public record ApiError(int status, ErrorCode code, String message, String traceId, List<FieldViolation> fieldErrors) {
    public ApiError {
        fieldErrors = List.copyOf(fieldErrors);
    }

    static ApiError of(int status, ErrorCode code, String traceId, List<FieldViolation> fields) {
        return new ApiError(status, code, code.message(), traceId, fields);
    }

    public record FieldViolation(String field, String message) {}
}
