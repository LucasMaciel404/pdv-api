package com.lucasmaciel404.pdv_api.dto.response;

import java.util.List;

/**
 * Página do histórico de pedidos.
 *
 * @param content       pedidos da página, do mais recente para o mais antigo
 * @param page          número da página (começa em 0)
 * @param size          tamanho da página pedido
 * @param totalElements total de pedidos que atendem aos filtros
 * @param totalPages    total de páginas
 * @param hasNext       existe página seguinte
 */
public record OrderHistoryPageResponse(
        List<OrderHistoryItemResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext
) {
}
