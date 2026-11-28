package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserEstablishmentRepository extends JpaRepository<UserEstablishment, UUID> {
    /**
     * Todos os vínculos do usuário. Um usuário pode participar de vários
     * estabelecimentos, então nunca use um retorno único aqui.
     */
    List<UserEstablishment> findAllByUser_Id(UUID userId);

    /** Vínculos de um estabelecimento com os usuários informados. */
    List<UserEstablishment> findAllByEstablishment_IdAndUser_IdIn(
            UUID establishmentId,
            Collection<UUID> userIds
    );

    boolean existsByUserIdAndEstablishmentIdAndRole(
            UUID userId,
            UUID establishmentId,
            UserRoleEnum role
    );

    boolean existsByUser_IdAndEstablishment_IdAndRole(
            UUID userId,
            UUID establishmentId,
            UserRoleEnum role
    );
    Optional<UserEstablishment>
    findByUser_IdAndEstablishment_Id(
            UUID userId,
            UUID establishmentId
    );
}
