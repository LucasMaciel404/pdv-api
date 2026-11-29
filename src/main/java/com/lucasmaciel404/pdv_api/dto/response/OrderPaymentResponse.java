package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentMethodEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentProviderEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TapPaymentMethodEnum;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderPaymentResponse(
        UUID id,
        PaymentMethodEnum method,
        PaymentProviderEnum provider,
        PaymentStatusEnum status,
        BigDecimal amount,
        BigDecimal receivedAmount,
        BigDecimal changeAmount,
        String transactionNsu,
        String authorizationCode,
        String createdByName,
        Instant createdAt,
        Instant confirmedAt,
        Instant rejectedAt,
        String rejectionReason,
        // InfiniteTap (V7). Só chegam ao OWNER: a visão do WAITER não inclui lançamentos Tap.
        TapPaymentMethodEnum tapPaymentMethod,
        Integer installments,
        String reportedOrderId,
        String cardBrand,
        String deviceUserId,
        String deviceAccessId,
        String merchantHandle,
        // Documento devolvido pelo app: sempre mascarado (só os 4 últimos dígitos).
        String merchantDocumentMasked,
        String deviceWarning,
        // Conta enviada ao app no início (snapshot V8) e conferência com o retorno.
        // handleMatches/documentMatches: null quando falta um dos lados; nunca aprovam nada.
        String sentHandle,
        String sentDocNumberMasked,
        Boolean handleMatches,
        Boolean documentMatches,
        // Retornos tardios ou divergentes (V10), em ordem de chegada; nunca alteram o pagamento.
        List<TapDeviceIncidentResponse> deviceIncidents,
        // Estornos (V13). amount continua sendo o valor recebido; estes campos não o alteram.
        // refundedAmount: estornos CONFIRMED (devolvido). pendingRefundAmount: PENDING (não devolvido).
        // refundableAmount: quanto ainda pode ser estornado (0 se o pagamento não está CONFIRMED).
        BigDecimal refundedAmount,
        BigDecimal pendingRefundAmount,
        BigDecimal refundableAmount
) {
}
