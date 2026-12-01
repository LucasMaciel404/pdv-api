package com.lucasmaciel404.pdv_api.model;

import com.lucasmaciel404.pdv_api.dto.enums.model.NotificationTypeEnum;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * Notificação persistente de um usuário (V15). Guarda os dados de exibição,
 * para que a lista não precise carregar ticket, comanda ou mesa.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "notifications")
public class NotificationModel {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "recipient_user_id", nullable = false, updatable = false)
    private UUID recipientUserId;

    @Column(name = "establishment_id", nullable = false, updatable = false)
    private UUID establishmentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30, updatable = false)
    private NotificationTypeEnum type;

    @Column(name = "ticket_id", updatable = false)
    private UUID ticketId;

    @Column(name = "order_id", updatable = false)
    private UUID orderId;

    @Column(name = "ticket_number", updatable = false)
    private Long ticketNumber;

    @Column(name = "table_number", updatable = false)
    private Integer tableNumber;

    @Column(name = "card_code", updatable = false)
    private String cardCode;

    @Column(nullable = false, length = 255, updatable = false)
    private String message;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "read_at")
    private Instant readAt;
}
