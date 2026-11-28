package com.lucasmaciel404.pdv_api.dto.request;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Pagamento InfiniteTap informado pelo dispositivo (somente OWNER). Fica
 * DEVICE_REPORTED até a conciliação manual: NSU e autorização vindos do
 * aparelho/deep link não confirmam pagamento.
 */
public record TapPaymentRequest(
        @NotNull @Positive @Digits(integer = 10, fraction = 2) BigDecimal amount,
        @Size(max = 100) String transactionNsu,
        @Size(max = 100) String authorizationCode,
        UUID clientRequestId
) {
}
