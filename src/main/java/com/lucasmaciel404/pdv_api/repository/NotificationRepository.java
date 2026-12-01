package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.dto.enums.model.NotificationTypeEnum;
import com.lucasmaciel404.pdv_api.model.NotificationModel;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface NotificationRepository extends JpaRepository<NotificationModel, UUID> {

    Page<NotificationModel> findByRecipientUserIdAndEstablishmentId(
            UUID recipientUserId,
            UUID establishmentId,
            Pageable pageable
    );

    Page<NotificationModel> findByRecipientUserIdAndEstablishmentIdAndReadAtIsNull(
            UUID recipientUserId,
            UUID establishmentId,
            Pageable pageable
    );

    long countByRecipientUserIdAndEstablishmentIdAndReadAtIsNull(UUID recipientUserId, UUID establishmentId);

    Optional<NotificationModel> findByIdAndRecipientUserIdAndEstablishmentId(
            UUID id,
            UUID recipientUserId,
            UUID establishmentId
    );

    boolean existsByRecipientUserIdAndTypeAndTicketId(
            UUID recipientUserId,
            NotificationTypeEnum type,
            UUID ticketId
    );

    /** Marca como lidas todas as notificações ainda não lidas do usuário no estabelecimento. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update NotificationModel n set n.readAt = :readAt"
            + " where n.recipientUserId = :userId and n.establishmentId = :establishmentId and n.readAt is null")
    int markAllRead(
            @Param("userId") UUID userId,
            @Param("establishmentId") UUID establishmentId,
            @Param("readAt") Instant readAt
    );
}
