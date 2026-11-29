package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Linha do histórico de pedidos (GET /order/history). Valores calculados pelo
 * servidor com as mesmas regras do resumo financeiro: comanda fechada usa os
 * valores gravados no fechamento; aberta usa o preço congelado dos itens e o
 * percentual congelado no primeiro pagamento (ou o padrão do estabelecimento).
 *
 * @param tableNumber     número da mesa da comanda
 * @param cardCode        código do cartão NFC; null em pedidos antigos sem cartão
 * @param paidAmount      soma dos pagamentos CONFIRMED
 * @param pendingAmount   soma dos PENDING e DEVICE_REPORTED (valor reservado)
 * @param balanceDue      total − pago; 0 quando {@code legacyUntracked}
 * @param legacyUntracked comanda encerrada antes do módulo de pagamentos, sem
 *                        histórico financeiro
 * @param canceledAt      instante do cancelamento (UTC); null se não cancelada
 * @param canceledByName  nome de quem cancelou; null se não cancelada
 * @param cancelReason    motivo informado no cancelamento, ou null
 * @param refundedAmount      estornos CONFIRMED (devolvido). paidAmount continua sendo o recebido
 * @param pendingRefundAmount estornos PENDING (ainda não devolvidos)
 * @param netPaidAmount       paidAmount − refundedAmount
 */
public record OrderHistoryItemResponse(
        UUID orderId,
        OrderStatusEnum status,
        Integer tableNumber,
        String cardCode,
        LocalDateTime createdAt,
        LocalDateTime closedAt,
        BigDecimal subtotalAmount,
        BigDecimal serviceFeePercentage,
        boolean serviceFeeWaived,
        BigDecimal serviceFeeAmount,
        BigDecimal totalAmount,
        BigDecimal paidAmount,
        BigDecimal pendingAmount,
        BigDecimal balanceDue,
        boolean legacyUntracked,
        java.time.Instant canceledAt,
        String canceledByName,
        String cancelReason,
        BigDecimal refundedAmount,
        BigDecimal pendingRefundAmount,
        BigDecimal netPaidAmount
) {
}
