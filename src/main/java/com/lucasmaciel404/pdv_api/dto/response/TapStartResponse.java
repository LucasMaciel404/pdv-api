package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.model.OrderPaymentModel;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Tentativa InfiniteTap iniciada (PENDING, valor reservado). O Mobile usa
 * {@code amountInCents} e {@code reference} para montar o Deep Link do app
 * InfinitePay; o retorno do app não confirma o pagamento.
 *
 * @param created false quando foi repetição do mesmo clientRequestId
 */
public record TapStartResponse(
        UUID paymentId,
        UUID orderId,
        PaymentStatusEnum status,
        BigDecimal amount,
        long amountInCents,
        String reference,
        boolean created,
        OrderFinancialSummaryResponse summary
) {
    public static TapStartResponse of(OrderPaymentModel payment, OrderFinancialSummaryResponse summary,
                                      boolean created) {
        return new TapStartResponse(
                payment.getId(),
                payment.getOrder().getId(),
                payment.getStatus(),
                payment.getAmount(),
                payment.getAmount().movePointRight(2).longValueExact(),
                payment.getId().toString(),
                created,
                summary
        );
    }
}
