package com.querysense.common.web;

import java.util.Objects;

public final class ApiException extends RuntimeException {
    private final ErrorCode code;

    public ApiException(ErrorCode code) {
        this(code, null);
    }

    public ApiException(ErrorCode code, Throwable cause) {
        super(Objects.requireNonNull(code).message(), cause);
        this.code = code;
    }

    public ErrorCode code() {
        return code;
    }
}
