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

    Optional<OrderPaymentModel> findByEstablishment_IdAndClientRequestId(UUID establishmentId, UUID clientRequestId);

    @Query("select coalesce(sum(p.amount), 0) from OrderPaymentModel p "
            + "where p.order.id = :orderId and p.status = :status")
    BigDecimal sumAmount(@Param("orderId") UUID orderId, @Param("status") PaymentStatusEnum status);

    @Query("select coalesce(sum(p.amount), 0) from OrderPaymentModel p "
            + "where p.order.id = :orderId and p.status in :statuses")
    BigDecimal sumAmountIn(@Param("orderId") UUID orderId, @Param("statuses") java.util.Collection<PaymentStatusEnum> statuses);
}
