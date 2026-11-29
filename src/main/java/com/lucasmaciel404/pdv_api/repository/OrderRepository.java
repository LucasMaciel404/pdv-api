package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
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

    /**
     * Congela o percentual da taxa nas comandas OPEN que ainda não têm
     * snapshot (abertas antes do snapshot na abertura), com o percentual que
     * elas já estavam usando. Chamado antes de mudar a configuração do
     * estabelecimento, para que nenhuma comanda aberta mude de valor.
     * Comandas CLOSED nunca são alteradas.
     *
     * @return quantidade de comandas congeladas
     */
    @Modifying(flushAutomatically = true)
    @Query("update OrderModel o set o.serviceFeePercentage = :percentage, o.serviceFeePercentageFrozen = true"
            + " where o.establishment.id = :establishmentId"
            + " and o.status = com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum.OPEN"
            + " and o.serviceFeePercentageFrozen = false")
    int freezeOpenOrdersServiceFee(
            @Param("establishmentId") UUID establishmentId,
            @Param("percentage") java.math.BigDecimal percentage
    );

    /**
     * Histórico: pedidos do estabelecimento criados em [from, to), nos status
     * informados. Paginado e ordenado no banco (pelo {@link Pageable}); mesa,
     * cartão e estabelecimento vêm na mesma consulta (sem N+1). Só associações
     * para um, então o LIMIT/OFFSET é aplicado pelo PostgreSQL.
     */
    @Query(
            value = "select o from OrderModel o"
                    + " join fetch o.table"
                    + " left join fetch o.card"
                    + " join fetch o.establishment"
                    + " left join fetch o.canceledBy"
                    + " where o.establishment.id = :establishmentId"
                    + " and o.status in :statuses"
                    + " and o.createdAt >= :from and o.createdAt < :to",
            countQuery = "select count(o) from OrderModel o"
                    + " where o.establishment.id = :establishmentId"
                    + " and o.status in :statuses"
                    + " and o.createdAt >= :from and o.createdAt < :to"
    )
    Page<OrderModel> findHistory(
            @Param("establishmentId") UUID establishmentId,
            @Param("statuses") Collection<OrderStatusEnum> statuses,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to,
            Pageable pageable
    );

}