package com.lucasmaciel404.pdv_api.dto.request;

import com.lucasmaciel404.pdv_api.dto.enums.model.TapPaymentMethodEnum;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Rota antiga de compatibilidade: registra direto o retorno do dispositivo
 * (DEVICE_REPORTED), sem início prévio. Somente OWNER; nunca confirma.
 *
 * Mínimo de R$ 1,00. Modalidade e parcelas são opcionais aqui (contrato
 * antigo), mas, se informadas, seguem as mesmas regras do início da
 * tentativa. Como não houve tentativa iniciada, não existe referência para
 * comparar o order_id: ele é apenas guardado. O fluxo novo é
 * start → device-report.
 */
public record TapPaymentRequest(
        @NotNull @Positive @Digits(integer = 10, fraction = 2) BigDecimal amount,
        @Size(max = 100) String transactionNsu,
        @Size(max = 100) String authorizationCode,
        UUID clientRequestId,
        TapPaymentMethodEnum paymentMethod,
        Integer installments,
        @Size(max = 100) String orderId,
        @Size(max = 40) String cardBrand,
        @Size(max = 100) String userId,
        @Size(max = 100) String accessId,
        @Size(max = 100) String handle,
        @Size(max = 32) @Pattern(regexp = "[0-9./-]*", message = "documento deve conter apenas dígitos e pontuação")
        String merchantDocument,
        @Size(max = 255) String warning
) {
    public TapPaymentRequest(BigDecimal amount, String transactionNsu, String authorizationCode, UUID clientRequestId) {
        this(amount, transactionNsu, authorizationCode, clientRequestId,
                null, null, null, null, null, null, null, null, null);
    }

    public TapDeviceReportRequest report() {
        return new TapDeviceReportRequest(orderId, transactionNsu, authorizationCode, cardBrand, userId, accessId,
                handle, merchantDocument, warning);
    }
}
