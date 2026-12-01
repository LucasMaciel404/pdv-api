package com.lucasmaciel404.pdv_api.realtime;

/**
 * Recusa de um frame STOMP (autenticação, destino ou permissão). O código vai
 * no header {@code message} do frame ERROR, e o servidor fecha a sessão.
 */
public class RealtimeAccessException extends RuntimeException {

    private final String code;

    public RealtimeAccessException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
