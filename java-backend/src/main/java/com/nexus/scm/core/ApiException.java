package com.nexus.scm.core;

import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;

public class ApiException extends RuntimeException {
    private final String code;
    private final HttpStatus status;
    private final List<String> details;
    private final Map<String, String> fieldErrors;

    public ApiException(String code, String message, HttpStatus status) {
        this(code, message, status, List.of(), null);
    }

    public ApiException(String code, String message, HttpStatus status, List<String> details) {
        this(code, message, status, details, null);
    }

    public ApiException(
            String code,
            String message,
            HttpStatus status,
            List<String> details,
            Map<String, String> fieldErrors
    ) {
        super(message);
        this.code = code;
        this.status = status;
        this.details = details == null ? List.of() : details;
        this.fieldErrors = fieldErrors;
    }

    public String getCode() {
        return code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public List<String> getDetails() {
        return details;
    }

    public Map<String, String> getFieldErrors() {
        return fieldErrors;
    }
}
