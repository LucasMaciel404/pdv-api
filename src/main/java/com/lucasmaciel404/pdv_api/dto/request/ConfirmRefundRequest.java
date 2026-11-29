package com.lucasmaciel404.pdv_api.dto.request;

import jakarta.validation.constraints.Size;

/**
 * Confirmação de que o estorno foi feito fora do CardOrder (somente OWNER).
 *
 * @param providerReference opcional: referência do estorno no provedor (ex.:
 *                          identificador exibido no app InfinitePay). Nunca é
 *                          conferida com o provedor; serve para conciliação.
 */
public record ConfirmRefundRequest(@Size(max = 100) String providerReference) {
}
