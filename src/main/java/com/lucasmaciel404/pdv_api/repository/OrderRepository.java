package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<OrderModel, UUID> {
    /** Pedido só é encontrado dentro do estabelecimento informado. */
    Optional<OrderModel> findByIdAndEstablishment_Id(UUID id, UUID establishmentId);

    /** Mesmo filtro, com lock de escrita, para serializar o fechamento. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from OrderModel o where o.id = :id and o.establishment.id = :establishmentId")
    Optional<OrderModel> lockByIdAndEstablishmentId(
            @Param("id") UUID id,
            @Param("establishmentId") UUID establishmentId
    );

    /** Comanda aberta do cartão. O índice ux_orders_open_card garante no máximo uma. */
    Optional<OrderModel> findFirstByCard_IdAndStatus(UUID cardId, OrderStatusEnum status);

    boolean existsByCard_IdAndStatus(UUID cardId, OrderStatusEnum status);

    /** Comandas abertas de várias mesas (para derivar a ocupação numa listagem). */
    List<OrderModel> findByTable_IdInAndStatus(Collection<UUID> tableIds, OrderStatusEnum status);

    OrderModel findByTable_IdAndStatus(UUID id, OrderStatusEnum status);
    boolean existsByTable_Id(UUID tableId);

    boolean existsByTable_IdAndStatus(
            UUID tableId,
            OrderStatusEnum status
    );

    /** Dashboard: comandas do estabelecimento fechadas no intervalo [start, end). */
    List<OrderModel>
    findByEstablishment_IdAndStatusAndClosedAtGreaterThanEqualAndClosedAtLessThan(
            UUID establishmentId,
            OrderStatusEnum status,
            LocalDateTime start,
            LocalDateTime end
    );

}