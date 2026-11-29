package com.lucasmaciel404.pdv_api.dto.request;

import jakarta.validation.constraints.Size;

/**
 * Corpo opcional de POST /order/cancel/{orderId}.
 *
 * @param reason motivo do cancelamento (opcional, até 255 caracteres; em
 *               branco = sem motivo)
 */
public record CancelOrderRequest(
        @Size(max = 255, message = "O motivo pode ter no máximo 255 caracteres.")
        String reason
) {
}
