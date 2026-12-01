package com.lucasmaciel404.pdv_api.dto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Item enviado em POST /order/items.
 *
 * @param productId produto do estabelecimento
 * @param quantity  quantidade (maior que zero)
 * @param price     ignorado: o preço é sempre o do produto no servidor
 * @param notes     observação opcional para a cozinha (até 255 caracteres);
 *                  fica só no ticket de produção, não altera o item da comanda
 */
public record PedidoDTO(
        UUID productId,
        Integer quantity,
        BigDecimal price,
        String notes
) {
    /** Item sem observação (contrato anterior à cozinha). */
    public PedidoDTO(UUID productId, Integer quantity, BigDecimal price) {
        this(productId, quantity, price, null);
    }
}
