package com.lucasmaciel404.pdv_api.exception;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Escreve um {@link ApiError} diretamente na resposta. Usado pelos filtros de
 * segurança e de rate limit, que respondem antes do DispatcherServlet e por
 * isso não passam pelo {@link GlobalExceptionHandler}.
 *
 * O JSON é montado aqui, sem depender da versão do Jackson, com o mesmo
 * formato que o handler global produz.
 */
public final class ApiErrorWriter {

    private ApiErrorWriter() {
    }

    public static void write(
            HttpServletRequest request,
            HttpServletResponse response,
            int status,
            String code,
            String message
    ) throws IOException {
        ApiError error = ApiError.of(status, code, message, request.getRequestURI());

        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(toJson(error));
    }

    static String toJson(ApiError error) {
        StringBuilder json = new StringBuilder(160)
                .append("{\"status\":").append(error.status())
                .append(",\"code\":").append(quote(error.code()))
                .append(",\"message\":").append(quote(error.message()))
                .append(",\"path\":").append(quote(error.path()))
                .append(",\"timestamp\":").append(quote(error.timestamp()))
                .append(",\"fields\":[");

        for (int i = 0; i < error.fields().size(); i++) {
            ApiError.FieldError field = error.fields().get(i);
            if (i > 0) {
                json.append(',');
            }
            json.append("{\"field\":").append(quote(field.field()))
                    .append(",\"message\":").append(quote(field.message()))
                    .append('}');
        }

        return json.append("]}").toString();
    }

    private static String quote(String value) {
        if (value == null) {
            return "null";
        }

        StringBuilder out = new StringBuilder(value.length() + 2).append('"');
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
