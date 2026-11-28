package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentMethodEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentProviderEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TapPaymentMethodEnum;

import java.math.BigDecimal;
import java.time.Instant;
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
        String merchantDocument,
        String deviceWarning
) {
}
