package com.lucasmaciel404.pdv_api.dto.response;

import java.util.List;

/**
 * Página de notificações, da mais recente para a mais antiga.
 *
 * @param unreadCount não lidas do usuário no estabelecimento (todas, não só da página)
 */
public record NotificationPageResponse(
        List<NotificationResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext,
        long unreadCount
) {
}
