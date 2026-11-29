package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserEstablishmentRepository extends JpaRepository<UserEstablishment, UUID> {
    /** Membros do estabelecimento, com o usuário na mesma consulta. */
    @Query("select ue from UserEstablishment ue join fetch ue.user where ue.establishment.id = :establishmentId")
    List<UserEstablishment> findMembers(@Param("establishmentId") UUID establishmentId);

    /** Vínculos com o papel informado cuja conta de usuário está ativa. */
    @Query("select count(ue) from UserEstablishment ue"
            + " where ue.establishment.id = :establishmentId and ue.role = :role and ue.user.active = true")
    long countActiveByEstablishmentAndRole(
            @Param("establishmentId") UUID establishmentId,
            @Param("role") UserRoleEnum role
    );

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
