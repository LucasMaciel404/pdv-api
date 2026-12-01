package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.NotificationTypeEnum;

import java.time.Instant;
import java.util.UUID;

/**
 * Notificação do usuário autenticado.
 *
 * @param type         ORDER_READY: ticket da cozinha pronto
 * @param ticketId     ticket que gerou a notificação
 * @param ticketNumber número do ticket na fila da cozinha
 * @param orderId      comanda do ticket
 * @param tableNumber  mesa no envio
 * @param cardCode     cartão no envio (abre a comanda por GET /order/by-card)
 * @param readAt       quando foi lida, ou null
 */
public record NotificationResponse(
        UUID id,
        NotificationTypeEnum type,
        UUID establishmentId,
        UUID ticketId,
        Long ticketNumber,
        UUID orderId,
        Integer tableNumber,
        String cardCode,
        String message,
        Instant createdAt,
        Instant readAt,
        boolean read
) {
}
