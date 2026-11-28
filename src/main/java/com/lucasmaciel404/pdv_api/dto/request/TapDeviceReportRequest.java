package com.lucasmaciel404.pdv_api.dto.request;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Parâmetros que o app InfinitePay devolve na result_url (sucesso ou erro).
 * Apenas informativos: nunca confirmam o pagamento. {@code orderId} precisa
 * ser exatamente a referência da tentativa iniciada.
 */
public record TapDeviceReportRequest(
        @Size(max = 100) String orderId,
        @Size(max = 100) String transactionNsu,
        @Size(max = 100) String authorizationCode,
        @Size(max = 40) String cardBrand,
        @Size(max = 100) String userId,
        @Size(max = 100) String accessId,
        @Size(max = 100) String handle,
        @Size(max = 32) @Pattern(regexp = "[0-9./-]*", message = "documento deve conter apenas dígitos e pontuação")
        String merchantDocument,
        @Size(max = 255) String warning
) {
    /** Somente NSU e autorização (rota antiga e testes). */
    public TapDeviceReportRequest(String orderId, String transactionNsu, String authorizationCode) {
        this(orderId, transactionNsu, authorizationCode, null, null, null, null, null, null);
    }
}
