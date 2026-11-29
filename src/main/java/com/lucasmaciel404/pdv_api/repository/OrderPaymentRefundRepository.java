package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.dto.enums.model.RefundStatusEnum;
import com.lucasmaciel404.pdv_api.model.OrderPaymentRefundModel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderPaymentRefundRepository extends JpaRepository<OrderPaymentRefundModel, UUID> {

    List<OrderPaymentRefundModel> findAllByOrder_IdOrderByRequestedAtAsc(UUID orderId);

    List<OrderPaymentRefundModel> findAllByPayment_IdOrderByRequestedAtAsc(UUID paymentId);

    Optional<OrderPaymentRefundModel> findByIdAndOrder_Id(UUID id, UUID orderId);

    Optional<OrderPaymentRefundModel> findByEstablishment_IdAndClientRequestId(UUID establishmentId, UUID clientRequestId);

    boolean existsByPayment_IdAndStatus(UUID paymentId, RefundStatusEnum status);

    @Query("select coalesce(sum(r.amount), 0) from OrderPaymentRefundModel r"
            + " where r.payment.id = :paymentId and r.status = :status")
    BigDecimal sumByPaymentAndStatus(@Param("paymentId") UUID paymentId, @Param("status") RefundStatusEnum status);

    /** Soma por pagamento e status. */
    interface RefundTotals {
        UUID getGroupId();

        RefundStatusEnum getStatus();

        BigDecimal getAmount();
    }

    /** Estornos dos pagamentos de uma comanda, agrupados por pagamento (resumo financeiro). */
    @Query("select r.payment.id as groupId, r.status as status, coalesce(sum(r.amount), 0) as amount"
            + " from OrderPaymentRefundModel r where r.order.id = :orderId group by r.payment.id, r.status")
    List<RefundTotals> sumByPaymentForOrder(@Param("orderId") UUID orderId);

    /** Estornos de várias comandas, agrupados por comanda (histórico, sem N+1). */
    @Query("select r.order.id as groupId, r.status as status, coalesce(sum(r.amount), 0) as amount"
            + " from OrderPaymentRefundModel r where r.order.id in :orderIds group by r.order.id, r.status")
    List<RefundTotals> sumByOrders(@Param("orderIds") Collection<UUID> orderIds);

    /**
     * Dashboard: estornos das comandas CLOSED do estabelecimento fechadas em
     * [start, end), agrupados por comanda e status. Uma consulta para o período.
     */
    @Query("select r.order.id as groupId, r.status as status, coalesce(sum(r.amount), 0) as amount"
            + " from OrderPaymentRefundModel r"
            + " where r.order.establishment.id = :establishmentId"
            + " and r.order.status = com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum.CLOSED"
            + " and r.order.closedAt >= :start and r.order.closedAt < :end"
            + " group by r.order.id, r.status")
    List<RefundTotals> sumForClosedOrders(
            @Param("establishmentId") UUID establishmentId,
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end
    );
}
