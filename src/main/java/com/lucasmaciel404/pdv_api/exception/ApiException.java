package com.lucasmaciel404.pdv_api.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * Erro de negócio com um código estável, para que o cliente reaja ao
 * {@code code} sem depender do texto da mensagem.
 */
@Getter
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }
}
