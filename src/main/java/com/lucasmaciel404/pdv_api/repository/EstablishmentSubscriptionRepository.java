package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EstablishmentSubscriptionRepository
        extends JpaRepository<EstablishmentSubscription, UUID> {

    Optional<EstablishmentSubscription> findByEstablishment_Id(UUID establishmentId);

    /** Assinaturas do dono ainda sem estabelecimento (pendentes de associação). */
    List<EstablishmentSubscription> findByOwnerUser_IdAndEstablishmentIsNull(UUID ownerUserId);

    /** Lock de escrita: dois eventos da mesma assinatura são aplicados em série. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from EstablishmentSubscription s where s.stripeSubscriptionId = :id")
    Optional<EstablishmentSubscription> lockByStripeSubscriptionId(@Param("id") String stripeSubscriptionId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from EstablishmentSubscription s where s.establishment.id = :establishmentId")
    Optional<EstablishmentSubscription> lockByEstablishmentId(@Param("establishmentId") UUID establishmentId);
}
