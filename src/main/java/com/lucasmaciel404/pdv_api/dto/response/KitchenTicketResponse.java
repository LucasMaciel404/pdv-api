package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.KitchenTicketStatusEnum;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Ticket de produção da cozinha: um envio de itens de uma comanda. Os dados de
 * exibição são o snapshot do momento do envio.
 *
 * @param ticketNumber         sequencial da cozinha; define a ordem da fila
 * @param tableNumber          mesa da comanda no envio
 * @param cardCode             cartão NFC da comanda no envio
 * @param sentByUserId         quem enviou (usuário autenticado no envio)
 * @param sentByName           nome de quem enviou, no envio
 * @param status               RECEIVED, IN_PREPARATION, READY ou CANCELED
 * @param statusChangedAt      última mudança de estado (igual a sentAt no envio)
 */
public record KitchenTicketResponse(
        UUID id,
        long ticketNumber,
        UUID orderId,
        UUID establishmentId,
        Integer tableNumber,
        String cardCode,
        UUID sentByUserId,
        String sentByName,
        Instant sentAt,
        KitchenTicketStatusEnum status,
        Instant statusChangedAt,
        Instant preparationStartedAt,
        Instant readyAt,
        Instant canceledAt,
        List<Item> items
) {
    public record Item(
            UUID productId,
            String productName,
            int quantity,
            String notes
    ) {}
}
