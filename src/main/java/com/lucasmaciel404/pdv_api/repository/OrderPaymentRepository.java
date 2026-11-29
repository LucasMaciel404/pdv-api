package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.model.OrderPaymentModel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderPaymentRepository extends JpaRepository<OrderPaymentModel, UUID> {

    List<OrderPaymentModel> findAllByOrder_IdOrderByCreatedAtAsc(UUID orderId);

    Optional<OrderPaymentModel> findByIdAndOrder_Id(UUID id, UUID orderId);

    /** Existe pagamento da comanda em algum dos status informados. */
    boolean existsByOrder_IdAndStatusIn(UUID orderId, java.util.Collection<PaymentStatusEnum> statuses);

    Optional<OrderPaymentModel> findByEstablishment_IdAndClientRequestId(UUID establishmentId, UUID clientRequestId);

    @Query("select coalesce(sum(p.amount), 0) from OrderPaymentModel p "
            + "where p.order.id = :orderId and p.status = :status")
    BigDecimal sumAmount(@Param("orderId") UUID orderId, @Param("status") PaymentStatusEnum status);

    @Query("select coalesce(sum(p.amount), 0) from OrderPaymentModel p "
            + "where p.order.id = :orderId and p.status in :statuses")
    BigDecimal sumAmountIn(@Param("orderId") UUID orderId, @Param("statuses") java.util.Collection<PaymentStatusEnum> statuses);

    /** Soma e quantidade de pagamentos por comanda e status. */
    interface OrderPaymentTotals {
        UUID getOrderId();

        PaymentStatusEnum getStatus();

        BigDecimal getAmount();

        long getPayments();
    }

    /** Totais de pagamento de várias comandas numa consulta (histórico, sem N+1). */
    @Query("select p.order.id as orderId, p.status as status,"
            + " coalesce(sum(p.amount), 0) as amount, count(p) as payments"
            + " from OrderPaymentModel p where p.order.id in :orderIds"
            + " group by p.order.id, p.status")
    List<OrderPaymentTotals> sumByOrderAndStatus(@Param("orderIds") java.util.Collection<UUID> orderIds);
}
