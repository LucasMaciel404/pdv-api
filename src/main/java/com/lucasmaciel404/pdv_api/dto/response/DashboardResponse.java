package com.lucasmaciel404.pdv_api.dto.response;

import java.math.BigDecimal;
import java.util.List;

/**
 * Dashboard do OWNER (GET /dashboard/establishment/{id}?period=today|7d|30d).
 *
 * <ul>
 *   <li>{@code revenue}: vendas finalizadas (bruto), soma do {@code totalAmount}
 *       congelado das comandas CLOSED cujo {@code closedAt} cai no período
 *       (subtotal + taxa efetivamente cobrada, já considerando a dispensa).
 *       Comandas abertas ou canceladas não entram.</li>
 *   <li>{@code completedOrders}: quantidade dessas comandas;
 *       {@code averageTicket} = revenue / completedOrders (bruto).</li>
 *   <li>{@code refundedAmount}: estornos CONFIRMED (dinheiro efetivamente
 *       devolvido) dessas mesmas comandas, em qualquer data de confirmação.</li>
 *   <li>{@code pendingRefundAmount}: estornos PENDING dessas comandas.
 *       Informativo: ainda não devolvidos, não reduzem o líquido.
 *       FAILED e CANCELED não entram em nenhum campo.</li>
 *   <li>{@code netRevenue}: revenue − refundedAmount.</li>
 *   <li>{@code salesByDay}: o mesmo bruto e líquido agrupados pela data de
 *       fechamento da comanda.</li>
 *   <li>{@code topProducts}: por quantidade; {@code revenue} do produto é o
 *       valor dos itens pelo preço congelado, sem a taxa de serviço (bruto).</li>
 * </ul>
 */
public record DashboardResponse(
        BigDecimal revenue,
        long completedOrders,
        BigDecimal averageTicket,
        List<SaleByDay> salesByDay,
        List<TopProduct> topProducts,
        BigDecimal refundedAmount,
        BigDecimal pendingRefundAmount,
        BigDecimal netRevenue
) {
    public record SaleByDay(
            String date,
            BigDecimal revenue,
            BigDecimal netRevenue
    ) {}

    public record TopProduct(
            String productId,
            String name,
            long quantity,
            BigDecimal revenue
    ) {}
}
