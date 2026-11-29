package com.lucasmaciel404.pdv_api.service.payment;

import com.lucasmaciel404.pdv_api.repository.OrderPaymentRefundRepository.RefundTotals;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Estornos de um pagamento (ou de uma comanda), separados por situação.
 *
 * @param refunded estornos CONFIRMED: dinheiro efetivamente devolvido
 * @param pending  estornos PENDING: solicitados, ainda não devolvidos; o valor
 *                 fica reservado e não pode ser estornado de novo
 */
public record RefundSums(BigDecimal refunded, BigDecimal pending) {

    public static final RefundSums NONE = new RefundSums(BigDecimal.ZERO, BigDecimal.ZERO);

    /** Agrupa as linhas (pagamento ou comanda → status → soma). FAILED e CANCELED não contam. */
    public static Map<UUID, RefundSums> byGroup(List<RefundTotals> rows) {
        Map<UUID, RefundSums> result = new HashMap<>();
        for (RefundTotals row : rows) {
            BigDecimal amount = row.getAmount() == null ? BigDecimal.ZERO : row.getAmount();
            RefundSums add = switch (row.getStatus()) {
                case CONFIRMED -> new RefundSums(amount, BigDecimal.ZERO);
                case PENDING -> new RefundSums(BigDecimal.ZERO, amount);
                case FAILED, CANCELED -> NONE;
            };
            result.merge(row.getGroupId(), add, RefundSums::plus);
        }
        return result;
    }

    public static RefundSums total(Collection<RefundSums> sums) {
        return sums.stream().reduce(NONE, RefundSums::plus);
    }

    public RefundSums plus(RefundSums other) {
        return new RefundSums(refunded.add(other.refunded), pending.add(other.pending));
    }

    /** Quanto de {@code paid} ainda pode ser estornado (nunca negativo). */
    public BigDecimal available(BigDecimal paid) {
        BigDecimal available = paid.subtract(refunded).subtract(pending);
        return OrderTotals.money(available.signum() < 0 ? BigDecimal.ZERO : available);
    }
}
