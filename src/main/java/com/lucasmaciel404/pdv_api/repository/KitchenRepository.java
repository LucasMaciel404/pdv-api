package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.model.KitchenModel;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface KitchenRepository extends JpaRepository<KitchenModel, UUID> {

    Optional<KitchenModel> findByEstablishment_Id(UUID establishmentId);

    boolean existsByEstablishment_Id(UUID establishmentId);

    /**
     * Cozinha com lock de escrita: serializa a numeração dos tickets
     * ({@code next_ticket_number}) entre envios simultâneos.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select k from KitchenModel k where k.establishment.id = :establishmentId")
    Optional<KitchenModel> lockByEstablishmentId(@Param("establishmentId") UUID establishmentId);
}
