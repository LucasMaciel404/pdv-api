package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Resultado de POST /order/cancel/{orderId}: a comanda cancelada, com o
 * registro do cancelamento e os valores gravados no momento do cancelamento
 * (os itens continuam na comanda; nada foi cobrado).
 *
 * @param canceledAt       instante do cancelamento (UTC)
 * @param canceledByUserId usuário que cancelou
 * @param cancelReason     motivo informado, ou null
 */
public record OrderCancellationResponse(
        UUID orderId,
        OrderStatusEnum status,
        Integer tableNumber,
        String cardCode,
        LocalDateTime createdAt,
        Instant canceledAt,
        UUID canceledByUserId,
        String canceledByName,
        String cancelReason,
        BigDecimal subtotalAmount,
        BigDecimal serviceFeePercentage,
        boolean serviceFeeWaived,
        BigDecimal serviceFeeAmount,
        BigDecimal totalAmount
) {
}
