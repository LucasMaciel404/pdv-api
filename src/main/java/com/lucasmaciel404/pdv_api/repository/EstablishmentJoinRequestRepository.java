package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.dto.enums.model.JoinRequestStatus;
import com.lucasmaciel404.pdv_api.model.EstablishmentJoinRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface EstablishmentJoinRequestRepository
        extends JpaRepository<EstablishmentJoinRequest, UUID> {

    /** Remove as solicitações do usuário no estabelecimento (remoção do vínculo). */
    long deleteByEstablishmentIdAndUserId(UUID establishmentId, UUID userId);

    boolean existsByEstablishmentIdAndUserIdAndStatus(
            UUID establishmentId,
            UUID userId,
            JoinRequestStatus status
    );

    List<EstablishmentJoinRequest> findByEstablishmentId(
            UUID establishmentId
    );

    List<EstablishmentJoinRequest> findByEstablishmentIdAndStatus(
            UUID establishmentId,
            JoinRequestStatus status
    );

    /** Solicitações feitas pelo próprio usuário. */
    List<EstablishmentJoinRequest> findByUserId(UUID userId);

    /** Solicitações de um estabelecimento feitas pelos usuários informados. */
    List<EstablishmentJoinRequest> findByEstablishmentIdAndUserIdIn(
            UUID establishmentId,
            Collection<UUID> userIds
    );
}