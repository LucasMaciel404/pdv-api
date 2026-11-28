package com.lucasmaciel404.pdv_api.dto.response;

import java.math.BigDecimal;
import java.util.List;

/**
 * Dashboard do OWNER (GET /dashboard/establishment/{id}?period=today|7d|30d).
 *
 * <ul>
 *   <li>{@code revenue}: vendas finalizadas, soma do {@code totalAmount}
 *       congelado das comandas CLOSED cujo {@code closedAt} cai no período
 *       (subtotal + taxa efetivamente cobrada, já considerando a dispensa).
 *       Não é o valor recebido por pagamento, e comandas abertas (inclusive com
 *       Tap PENDING/DEVICE_REPORTED) não entram.</li>
 *   <li>{@code completedOrders}: quantidade dessas comandas;
 *       {@code averageTicket} = revenue / completedOrders.</li>
 *   <li>{@code salesByDay}: a mesma receita agrupada pela data de fechamento.</li>
 *   <li>{@code topProducts}: por quantidade; {@code revenue} do produto é o
 *       valor dos itens pelo preço congelado, sem a taxa de serviço.</li>
 * </ul>
 */
public record DashboardResponse(
        BigDecimal revenue,
        long completedOrders,
        BigDecimal averageTicket,
        List<SaleByDay> salesByDay,
        List<TopProduct> topProducts
) {
    public record SaleByDay(
            String date,
            BigDecimal revenue
    ) {}

    public record TopProduct(
            String productId,
            String name,
            long quantity,
            BigDecimal revenue
    ) {}
}
