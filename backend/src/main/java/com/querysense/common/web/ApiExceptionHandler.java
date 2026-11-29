package com.querysense.common.web;

import com.querysense.llm.LlmException;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Object> handleDomain(ApiException exception, WebRequest request) {
        return respond(exception, exception.code().status(), exception.code(), HttpHeaders.EMPTY, List.of(), request);
    }

    @ExceptionHandler(LlmException.class)
    ResponseEntity<Object> handleLlm(LlmException exception, WebRequest request) {
        ErrorCode code = switch (exception.reason()) {
            case RATE_LIMITED -> ErrorCode.PROVIDER_RATE_LIMITED;
            case TIMEOUT, UNAVAILABLE, CIRCUIT_OPEN, MISCONFIGURED -> ErrorCode.LLM_UNAVAILABLE;
            case INVALID_RESPONSE, REJECTED -> ErrorCode.INVALID_INTENT;
        };
        return respond(exception, code.status(), code, HttpHeaders.EMPTY, List.of(), request);
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Object> handleDatabase(DataAccessException exception, WebRequest request) {
        ErrorCode code = exception instanceof QueryTimeoutException
                ? ErrorCode.QUERY_TIMEOUT : ErrorCode.DATABASE_EXECUTION_FAILED;
        return respond(exception, code.status(), code, HttpHeaders.EMPTY, List.of(), request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception exception, WebRequest request) {
        var declared = AnnotatedElementUtils.findMergedAnnotation(exception.getClass(), ResponseStatus.class);
        HttpStatusCode status = declared == null ? ErrorCode.INTERNAL_ERROR.status() : declared.code();
        return respond(exception, status, ErrorCode.fromStatus(status), HttpHeaders.EMPTY, List.of(), request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpRequestMethodNotSupported(
            HttpRequestMethodNotSupportedException exception, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        // Spring's default warning includes the client-supplied method token.
        return handleExceptionInternal(exception, null, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception exception, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<ApiError.FieldViolation> fields = List.of();
        if (exception instanceof MethodArgumentNotValidException invalid) {
            fields = invalid.getBindingResult().getAllErrors().stream()
                    .map(error -> violation(error instanceof FieldError field ? field.getField() : "request"))
                    .distinct().toList();
        } else if (exception instanceof HandlerMethodValidationException invalid && !invalid.isForReturnValue()) {
            fields = invalid.getParameterValidationResults().stream()
                    .flatMap(result -> {
                        if (result instanceof ParameterErrors errors && !errors.getFieldErrors().isEmpty()) {
                            return errors.getFieldErrors().stream().map(error -> violation(error.getField()));
                        }
                        return Stream.of(violation(publicParameterName(result.getMethodParameter())));
                    }).distinct().toList();
        }
        return respond(exception, status, ErrorCode.fromStatus(status), headers, fields, request);
    }

    private static String publicParameterName(MethodParameter parameter) {
        String fallback = parameter.getParameterName();
        var queryParameter = parameter.getParameterAnnotation(RequestParam.class);
        if (queryParameter != null) {
            return bindingName(queryParameter.name(), queryParameter.value(), fallback);
        }
        var pathVariable = parameter.getParameterAnnotation(PathVariable.class);
        if (pathVariable != null) {
            return bindingName(pathVariable.name(), pathVariable.value(), fallback);
        }
        var requestHeader = parameter.getParameterAnnotation(RequestHeader.class);
        if (requestHeader != null) {
            return bindingName(requestHeader.name(), requestHeader.value(), fallback);
        }
        return fallback;
    }

    private static String bindingName(String name, String value, String fallback) {
        if (StringUtils.hasText(name)) {
            return name;
        }
        return StringUtils.hasText(value) ? value : fallback;
    }

    private ResponseEntity<Object> respond(Exception exception, HttpStatusCode status, ErrorCode code,
                                           HttpHeaders frameworkHeaders, List<ApiError.FieldViolation> fields,
                                           WebRequest request) {
        var servletRequest = (ServletWebRequest) request;
        var response = servletRequest.getResponse();
        if (response != null && response.isCommitted()) {
            return null;
        }
        String traceId = RequestCorrelationFilter.traceId(servletRequest.getRequest());
        if (status.is5xxServerError()) {
            log.atError()
                    .addKeyValue("code", code.name())
                    .addKeyValue("exceptionType", exception.getClass().getSimpleName())
                    .log("http.request.failed");
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        for (String name : List.of(HttpHeaders.ALLOW, HttpHeaders.ACCEPT, HttpHeaders.ACCEPT_PATCH)) {
            if (frameworkHeaders.containsKey(name)) {
                headers.put(name, frameworkHeaders.get(name));
            }
        }
        var error = ApiError.of(status.value(), code, traceId, fields);
        return new ResponseEntity<>(error, headers, status);
    }

    private static ApiError.FieldViolation violation(String field) {
        if (field == null) {
            field = "request";
        }
        // Map keys and collection positions may come from the request.
        int bracket = field.indexOf('[');
        return new ApiError.FieldViolation(bracket < 0 ? field : field.substring(0, bracket), "Invalid value.");
    }
}
