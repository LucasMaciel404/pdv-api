package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentMethodEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.RefundStatusEnum;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Estorno de um pagamento (V13).
 *
 * @param paymentMethod                meio do pagamento original (CASH ou INFINITEPAY_TAP)
 * @param requiresExternalConfirmation sempre true: o CardOrder não executa o
 *                                     estorno; ele precisa ser feito fora (dinheiro
 *                                     devolvido ou estorno no app/suporte InfinitePay)
 *                                     e confirmado pelo OWNER
 * @param settlementMode               MANUAL_CASH ou MANUAL_INFINITEPAY: onde o
 *                                     estorno precisa ser feito
 * @param moneyReturned                true só com status CONFIRMED. PENDING nunca é
 *                                     dinheiro devolvido
 * @param providerReference            referência informada pelo OWNER na
 *                                     confirmação; não verificada com o provedor
 * @param failureReason                motivo de FAILED ou CANCELED
 */
public record RefundResponse(
        UUID id,
        UUID orderId,
        UUID paymentId,
        PaymentMethodEnum paymentMethod,
        BigDecimal amount,
        RefundStatusEnum status,
        String reason,
        boolean requiresExternalConfirmation,
        String settlementMode,
        boolean moneyReturned,
        Instant requestedAt,
        UUID requestedByUserId,
        String requestedByName,
        Instant confirmedAt,
        UUID confirmedByUserId,
        String confirmedByName,
        String providerReference,
        Instant resolvedAt,
        String resolvedByName,
        String failureReason
) {
}
