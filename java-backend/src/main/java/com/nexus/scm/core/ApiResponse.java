package com.nexus.scm.core;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record ApiResponse<T>(
        boolean success,
        T data,
        String message,
        ErrorDetail error,
        String timestamp
) {
    public record ErrorDetail(
            String code,
            String message,
            List<String> details,
            Map<String, String> fieldErrors,
            String traceId
    ) {}

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data, null, null, Instant.now().toString());
    }

    public static <T> ApiResponse<T> ok(T data, String message) {
        return new ApiResponse<>(true, data, message, null, Instant.now().toString());
    }

    public static ApiResponse<Void> error(
            String code,
            String message,
            List<String> details,
            Map<String, String> fieldErrors,
            String traceId
    ) {
        return new ApiResponse<>(
                false,
                null,
                message,
                new ErrorDetail(
                        code,
                        message,
                        details == null ? List.of() : details,
                        (fieldErrors == null || fieldErrors.isEmpty()) ? null : fieldErrors,
                        traceId
                ),
                Instant.now().toString()
        );
    }
}
