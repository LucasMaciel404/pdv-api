package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TapDeviceIncidentKindEnum;

import java.time.Instant;
import java.util.UUID;

/**
 * Retorno do InfiniteTap tardio ou divergente (somente OWNER). Dados para
 * investigação; o documento vem sempre mascarado.
 *
 * @param paymentStatus estado do pagamento quando o retorno chegou
 */
public record TapDeviceIncidentResponse(
        UUID id,
        TapDeviceIncidentKindEnum kind,
        PaymentStatusEnum paymentStatus,
        Instant reportedAt,
        String reportedByName,
        String reportedOrderId,
        String transactionNsu,
        String authorizationCode,
        String cardBrand,
        String deviceUserId,
        String deviceAccessId,
        String merchantHandle,
        String merchantDocumentMasked,
        String deviceWarning
) {
}
