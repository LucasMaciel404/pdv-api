package com.lucasmaciel404.pdv_api.exception;

import java.time.Instant;
import java.util.List;

/**
 * Corpo único de erro da API.
 *
 * <pre>
 * {
 *   "status": 403,
 *   "code": "PERMISSION_DENIED",
 *   "message": "...",
 *   "path": "/...",
 *   "timestamp": "2026-11-28T12:00:00Z",
 *   "fields": []
 * }
 * </pre>
 *
 * O {@code timestamp} é uma string ISO-8601 (UTC), para que o formato não
 * dependa da configuração do serializador.
 */
public record ApiError(
        int status,
        String code,
        String message,
        String path,
        String timestamp,
        List<FieldError> fields
) {
    public record FieldError(String field, String message) {}

    public static ApiError of(int status, String code, String message, String path) {
        return of(status, code, message, path, List.of());
    }

    public static ApiError of(
            int status,
            String code,
            String message,
            String path,
            List<FieldError> fields
    ) {
        return new ApiError(
                status,
                code,
                message,
                path,
                Instant.now().toString(),
                fields == null ? List.of() : List.copyOf(fields)
        );
    }
}
