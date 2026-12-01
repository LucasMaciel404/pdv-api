package com.lucasmaciel404.pdv_api.realtime;

import com.lucasmaciel404.pdv_api.dto.response.KitchenTicketResponse;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento da fila da cozinha, publicado em
 * {@code /topic/establishments/{establishmentId}/kitchen} somente depois do
 * commit. Traz o ticket completo: o cliente substitui o ticket pelo id (sem
 * duplicar em reconexões) e descarta um evento com statusChangedAt mais
 * antigo que o que já tem.
 *
 * @param event TICKET_CREATED ou TICKET_UPDATED
 */
public record KitchenTicketRealtimeEvent(
        String event,
        UUID establishmentId,
        KitchenTicketResponse ticket,
        Instant occurredAt
) {
    public static final String TICKET_CREATED = "TICKET_CREATED";
    public static final String TICKET_UPDATED = "TICKET_UPDATED";
}
