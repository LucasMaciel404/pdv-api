package com.lucasmaciel404.pdv_api.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Visão da comanda para a tela do Mobile: GET /order/by-card/{cardCode} e
 * POST /order/items devolvem este mesmo formato.
 *
 * <ul>
 *   <li>{@code items[].price}: preço congelado no item quando ele foi incluído
 *       ({@code items[].product.unitPrice} é o preço atual do produto, só informativo).</li>
 *   <li>Subtotal, taxa e total: calculados pelo servidor com a mesma regra do
 *       resumo financeiro (percentual congelado no primeiro pagamento, dispensa
 *       da taxa e, na comanda fechada, os valores gravados no fechamento).</li>
 * </ul>
 */
public record GetOrderByCardIdResponse(
        String orderId,
        String status,
        Integer tableNumber,
        List<OrderItemResponse> items,
        BigDecimal subtotalAmount,
        BigDecimal serviceFeePercentage,
        BigDecimal serviceFeeAmount,
        BigDecimal totalAmount,
        LocalDateTime createdAt,
        LocalDateTime closedAt,
        boolean serviceFeeWaived
) {}