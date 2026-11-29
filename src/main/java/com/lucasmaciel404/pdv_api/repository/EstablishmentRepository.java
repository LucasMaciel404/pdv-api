package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.model.Establishment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface EstablishmentRepository extends JpaRepository<Establishment, UUID> {

    /** Busca do fluxo de entrada: somente estabelecimentos ativos, por nome. */
    java.util.List<Establishment> findByActiveTrueOrderByNameAsc();

    /**
     * Lock de escrita no estabelecimento: serializa as alterações de vínculos
     * (papel e remoção), para que duas operações simultâneas não deixem o
     * estabelecimento sem OWNER.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Establishment e where e.id = :id")
    Optional<Establishment> lockById(@Param("id") UUID id);
}
