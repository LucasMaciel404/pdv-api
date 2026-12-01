package com.lucasmaciel404.pdv_api.realtime;

import com.lucasmaciel404.pdv_api.dto.response.NotificationResponse;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento de notificação enviado ao próprio usuário em
 * {@code /user/queue/notifications}, somente depois do commit.
 *
 * @param event          NOTIFICATION_CREATED, NOTIFICATION_READ ou NOTIFICATIONS_READ_ALL
 * @param establishmentId estabelecimento da notificação (o cliente ignora os
 *                       de outro estabelecimento que não o ativo)
 * @param notification   notificação criada ou lida (null em NOTIFICATIONS_READ_ALL)
 * @param unreadCount    não lidas do usuário no estabelecimento após a operação
 */
public record NotificationRealtimeEvent(
        String event,
        UUID establishmentId,
        NotificationResponse notification,
        long unreadCount,
        Instant occurredAt
) {
    public static final String NOTIFICATION_CREATED = "NOTIFICATION_CREATED";
    public static final String NOTIFICATION_READ = "NOTIFICATION_READ";
    public static final String NOTIFICATIONS_READ_ALL = "NOTIFICATIONS_READ_ALL";

    /** Envelope interno: destinatário (e-mail = principal da sessão STOMP) e conteúdo. */
    public record Delivery(String recipientEmail, NotificationRealtimeEvent payload) {
    }
}
