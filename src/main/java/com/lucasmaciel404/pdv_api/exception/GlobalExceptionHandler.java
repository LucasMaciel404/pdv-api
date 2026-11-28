package com.lucasmaciel404.pdv_api.exception;

import jakarta.persistence.EntityNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.beans.TypeMismatchException;

import java.util.List;

/**
 * Converte todas as exceções da camada MVC no corpo único {@link ApiError}.
 *
 * <ul>
 *   <li>400: validação (com {@code fields}), corpo malformado, parâmetro inválido.</li>
 *   <li>401/403: erros de autenticação e permissão lançados pelos serviços.</li>
 *   <li>404: recurso inexistente.</li>
 *   <li>409: conflitos de estado.</li>
 *   <li>500: qualquer erro inesperado, sem expor mensagem ou stack trace.</li>
 * </ul>
 *
 * Erros dos filtros de segurança e de rate limit usam o mesmo formato, pelo
 * {@link ApiErrorWriter}.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    static final String INTERNAL_ERROR_MESSAGE = "Erro interno. Tente novamente mais tarde.";

    // ---------------------------------------------------------------------
    // Exceções da aplicação
    // ---------------------------------------------------------------------

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiError> handleApiException(ApiException ex, HttpServletRequest request) {
        return build(ex.getStatus(), ex.getCode(), ex.getMessage(), request.getRequestURI());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiError> handleResponseStatus(
            ResponseStatusException ex,
            HttpServletRequest request
    ) {
        HttpStatusCode status = ex.getStatusCode();
        String message = ex.getReason() != null
                ? ex.getReason()
                : defaultMessage(status);

        return build(status, ErrorCodes.forStatus(status), message, request.getRequestURI());
    }

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<ApiError> handleNotFound(EntityNotFoundException ex, HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND, ex.getMessage(), request.getRequestURI());
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ApiError> handleIllegalState(IllegalStateException ex, HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, ErrorCodes.CONFLICT, ex.getMessage(), request.getRequestURI());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> handleIllegalArgument(
            IllegalArgumentException ex,
            HttpServletRequest request
    ) {
        return build(HttpStatus.BAD_REQUEST, ErrorCodes.BAD_REQUEST, ex.getMessage(), request.getRequestURI());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataIntegrity(
            DataIntegrityViolationException ex,
            HttpServletRequest request
    ) {
        String cause = String.valueOf(ex.getMostSpecificCause().getMessage());
        LOGGER.warn("Violação de integridade em {}: {}", request.getRequestURI(), cause);

        // Índices da V2: a mesma regra que o serviço já verifica com lock.
        if (cause.contains("ux_orders_open_table")) {
            return build(HttpStatus.CONFLICT, "TABLE_OCCUPIED",
                    "Table is already linked to another card.", request.getRequestURI());
        }
        if (cause.contains("ux_orders_open_card")) {
            return build(HttpStatus.CONFLICT, "CARD_IN_USE",
                    "Card is already linked to another table.", request.getRequestURI());
        }

        return build(
                HttpStatus.CONFLICT,
                ErrorCodes.CONFLICT,
                "A operação conflita com o estado atual dos dados.",
                request.getRequestURI()
        );
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        return build(
                HttpStatus.FORBIDDEN,
                ErrorCodes.PERMISSION_DENIED,
                "Você não tem permissão para executar esta operação.",
                request.getRequestURI()
        );
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception ex, HttpServletRequest request) {
        LOGGER.error("Erro inesperado em {} {}", request.getMethod(), request.getRequestURI(), ex);
        return build(
                HttpStatus.INTERNAL_SERVER_ERROR,
                ErrorCodes.INTERNAL_ERROR,
                INTERNAL_ERROR_MESSAGE,
                request.getRequestURI()
        );
    }

    // ---------------------------------------------------------------------
    // Exceções padrão do Spring MVC (tratadas pela classe base)
    // ---------------------------------------------------------------------

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        List<ApiError.FieldError> fields = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> new ApiError.FieldError(error.getField(), error.getDefaultMessage()))
                .toList();

        return validationError(fields, request);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        List<ApiError.FieldError> fields = ex.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream()
                        .map(error -> new ApiError.FieldError(
                                fieldName(error, result.getMethodParameter().getParameterName()),
                                error.getDefaultMessage()
                        )))
                .toList();

        return validationError(fields, request);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex,
            Object body,
            HttpHeaders headers,
            HttpStatusCode statusCode,
            WebRequest request
    ) {
        String message = switch (ex) {
            case HttpMessageNotReadableException ignored -> "Corpo da requisição inválido ou malformado.";
            case TypeMismatchException ignored -> "Parâmetro com formato inválido.";
            case NoResourceFoundException ignored -> "Recurso não encontrado.";
            case HttpRequestMethodNotSupportedException ignored -> "Método HTTP não suportado nesta rota.";
            case HttpMediaTypeNotSupportedException ignored -> "Tipo de conteúdo não suportado.";
            default -> defaultMessage(statusCode);
        };

        if (statusCode.is5xxServerError()) {
            LOGGER.error("Erro do Spring MVC em {}", path(request), ex);
            message = INTERNAL_ERROR_MESSAGE;
        }

        ApiError error = ApiError.of(statusCode.value(), ErrorCodes.forStatus(statusCode), message, path(request));
        return ResponseEntity.status(statusCode).headers(headers).body(error);
    }

    // ---------------------------------------------------------------------

    private ResponseEntity<Object> validationError(List<ApiError.FieldError> fields, WebRequest request) {
        ApiError error = ApiError.of(
                HttpStatus.BAD_REQUEST.value(),
                ErrorCodes.VALIDATION_ERROR,
                "Dados inválidos.",
                path(request),
                fields
        );
        return ResponseEntity.badRequest().body(error);
    }

    private static String fieldName(Object error, String parameterName) {
        if (error instanceof org.springframework.validation.FieldError fieldError) {
            return fieldError.getField();
        }
        return parameterName;
    }

    private static ResponseEntity<ApiError> build(
            HttpStatusCode status,
            String code,
            String message,
            String path
    ) {
        return ResponseEntity.status(status).body(ApiError.of(status.value(), code, message, path));
    }

    private static String path(WebRequest request) {
        if (request instanceof ServletWebRequest servletRequest) {
            return servletRequest.getRequest().getRequestURI();
        }
        return null;
    }

    private static String defaultMessage(HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> "Requisição inválida.";
            case 401 -> "Autenticação necessária.";
            case 403 -> "Você não tem permissão para executar esta operação.";
            case 404 -> "Recurso não encontrado.";
            case 409 -> "A operação conflita com o estado atual.";
            default -> status.is5xxServerError() ? INTERNAL_ERROR_MESSAGE : "Requisição inválida.";
        };
    }
}
