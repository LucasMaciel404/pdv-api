package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.dto.enums.model.KitchenTicketStatusEnum;
import com.lucasmaciel404.pdv_api.model.KitchenTicketModel;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface KitchenTicketRepository extends JpaRepository<KitchenTicketModel, UUID> {

    /**
     * Página de ids da fila (sem carregar itens). A ordenação vem do
     * {@link Pageable} (ticketNumber). Os tickets da página são carregados em
     * seguida por {@link #findWithItemsByIdIn}, em uma única consulta: a fila
     * custa sempre duas consultas mais a contagem, sem N+1.
     */
    @Query(value = "select t.id from KitchenTicketModel t"
            + " where t.kitchen.id = :kitchenId and t.status in :statuses",
            countQuery = "select count(t) from KitchenTicketModel t"
                    + " where t.kitchen.id = :kitchenId and t.status in :statuses")
    Page<UUID> findQueueIds(
            @Param("kitchenId") UUID kitchenId,
            @Param("statuses") Collection<KitchenTicketStatusEnum> statuses,
            Pageable pageable
    );

    @Query("select distinct t from KitchenTicketModel t left join fetch t.items where t.id in :ids")
    List<KitchenTicketModel> findWithItemsByIdIn(@Param("ids") Collection<UUID> ids);

    @Query("select t from KitchenTicketModel t left join fetch t.items"
            + " where t.id = :id and t.establishment.id = :establishmentId")
    Optional<KitchenTicketModel> findWithItems(
            @Param("id") UUID id,
            @Param("establishmentId") UUID establishmentId
    );

    /** Ticket do estabelecimento com lock de escrita (mudança de estado). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from KitchenTicketModel t where t.id = :id and t.establishment.id = :establishmentId")
    Optional<KitchenTicketModel> lockByIdAndEstablishmentId(
            @Param("id") UUID id,
            @Param("establishmentId") UUID establishmentId
    );

    /** Tickets da comanda nos estados informados, travados em ordem fixa (por id). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from KitchenTicketModel t where t.order.id = :orderId and t.status in :statuses order by t.id")
    List<KitchenTicketModel> lockByOrderAndStatusIn(
            @Param("orderId") UUID orderId,
            @Param("statuses") Collection<KitchenTicketStatusEnum> statuses
    );

    long countByOrder_Id(UUID orderId);
}
