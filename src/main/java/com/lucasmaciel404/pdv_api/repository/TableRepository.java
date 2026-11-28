package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.model.TableModel;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * A mesa não guarda mais o cartão (V2): a ocupação vem dos pedidos OPEN.
 */
public interface TableRepository
        extends JpaRepository<TableModel, UUID> {

    List<TableModel> findByEstablishmentId(UUID establishmentId);

    /**
     * Mesa do estabelecimento com lock de escrita (SELECT ... FOR UPDATE),
     * para serializar a abertura de comandas na mesma mesa.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from TableModel t where t.id = :id and t.establishment.id = :establishmentId")
    Optional<TableModel> lockByIdAndEstablishmentId(
            @Param("id") UUID id,
            @Param("establishmentId") UUID establishmentId
    );

    Optional<TableModel> findByIdAndEstablishmentId(
            UUID id,
            UUID establishmentId
    );

    boolean existsByNumberAndEstablishmentId(
            Integer number,
            UUID establishmentId
    );

    boolean existsByNumberAndEstablishmentIdAndIdNot(
            Integer number,
            UUID establishmentId,
            UUID id
    );

    Optional<TableModel> findByNumberAndEstablishmentId(
            Integer number,
            UUID establishmentId
    );
}