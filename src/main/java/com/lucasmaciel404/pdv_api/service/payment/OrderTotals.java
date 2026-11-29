package com.lucasmaciel404.pdv_api.service.payment;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.model.OrderItemsModel;
import com.lucasmaciel404.pdv_api.model.OrderModel;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Valores da comanda, sempre calculados no servidor.
 *
 * <ul>
 *   <li>Subtotal: soma de {@code unitPrice × quantidade} (preço copiado do
 *       produto na inclusão).</li>
 *   <li>Percentual da taxa: o congelado na comanda (no primeiro pagamento ou
 *       no fechamento); antes disso, o padrão do estabelecimento.</li>
 *   <li>Taxa dispensada pelo OWNER: zero.</li>
 *   <li>Comanda CLOSED: valores gravados no fechamento.</li>
 * </ul>
 */
public record OrderTotals(
        BigDecimal subtotal,
        BigDecimal serviceFeePercentage,
        boolean serviceFeeWaived,
        BigDecimal serviceFeeAmount,
        BigDecimal total
) {

    static final BigDecimal HUNDRED = new BigDecimal("100");

    /**
     * Valores gravados na própria comanda, sem recalcular pelos itens: fechada
     * (gravados no fechamento) ou cancelada por esta versão (gravados no
     * cancelamento, V12).
     */
    public static boolean hasRecordedTotals(OrderModel order) {
        if (order.getTotalAmount() == null) {
            return false;
        }
        return order.getStatus() == OrderStatusEnum.CLOSED
                || (order.getStatus() == OrderStatusEnum.CANCELED && order.getCanceledAt() != null);
    }

    public static OrderTotals of(OrderModel order, List<OrderItemsModel> items) {
        if (hasRecordedTotals(order)) {
            return new OrderTotals(
                    money(order.getSubtotalAmount()),
                    order.getServiceFeePercentage(),
                    order.isServiceFeeWaived(),
                    money(order.getServiceFeeAmount()),
                    money(order.getTotalAmount())
            );
        }

        BigDecimal subtotal = money(items.stream()
                .map(item -> item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add));

        BigDecimal percentage = effectivePercentage(order);
        BigDecimal fee = order.isServiceFeeWaived()
                ? money(BigDecimal.ZERO)
                : subtotal.multiply(percentage).divide(HUNDRED, 2, RoundingMode.HALF_UP);

        return new OrderTotals(subtotal, percentage, order.isServiceFeeWaived(), fee, money(subtotal.add(fee)));
    }

    /** Percentual congelado na comanda ou, se ainda não houver, o do estabelecimento. */
    public static BigDecimal effectivePercentage(OrderModel order) {
        BigDecimal percentage = order.isServiceFeePercentageFrozen() && order.getServiceFeePercentage() != null
                ? order.getServiceFeePercentage()
                : order.getEstablishment().getDefaultServiceFeePercentage();

        if (percentage == null) {
            percentage = BigDecimal.ZERO;
        }
        if (percentage.compareTo(BigDecimal.ZERO) < 0 || percentage.compareTo(HUNDRED) > 0) {
            throw new IllegalStateException("O percentual da taxa de serviço deve estar entre 0 e 100.");
        }
        return percentage.setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }
}
