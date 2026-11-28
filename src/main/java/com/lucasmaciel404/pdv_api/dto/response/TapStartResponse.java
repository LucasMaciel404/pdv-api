package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.model.OrderPaymentModel;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Tentativa InfiniteTap iniciada (PENDING, valor reservado). O Mobile monta o
 * Deep Link do app InfinitePay com {@code amountInCents} (amount),
 * {@code paymentMethod} (payment_method), {@code installments} (só no
 * crédito) e {@code reference} (order_id, que o retorno precisa repetir).
 * result_url, app_client_referrer e af_force_deeplink pertencem ao app e não
 * vêm do Backend. {@code handle} e {@code docNumber} (doc_number) vêm da configuração
 * InfinitePay do estabelecimento no momento do início (snapshot); a resposta é
 * só do OWNER. O retorno do app não confirma o pagamento.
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
        String paymentMethod,
        Integer installments,
        String handle,
        String docNumber,
        boolean created,
        OrderFinancialSummaryResponse summary
) {
    /** @param docNumber documento decriptado da conta enviada (somente na resposta ao OWNER) */
    public static TapStartResponse of(OrderPaymentModel payment, String docNumber, OrderFinancialSummaryResponse summary,
                                      boolean created) {
        return new TapStartResponse(
                payment.getId(),
                payment.getOrder().getId(),
                payment.getStatus(),
                payment.getAmount(),
                payment.getAmount().movePointRight(2).longValueExact(),
                payment.getId().toString(),
                payment.getTapPaymentMethod() != null ? payment.getTapPaymentMethod().deepLinkValue() : null,
                payment.getInstallments(),
                payment.getSentHandle(),
                docNumber,
                created,
                summary
        );
    }
}
