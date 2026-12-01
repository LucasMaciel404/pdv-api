package com.lucasmaciel404.pdv_api.dto.response;

import java.util.List;

/** Página da fila da cozinha, na ordem pedida (ticketNumber). */
public record KitchenTicketPageResponse(
        List<KitchenTicketResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext
) {
}
