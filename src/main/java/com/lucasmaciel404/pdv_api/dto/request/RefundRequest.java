package com.lucasmaciel404.pdv_api.dto.request;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Solicitação de estorno (somente OWNER).
 *
 * @param amount          valor a estornar; ausente = todo o valor ainda estornável
 * @param reason          motivo, obrigatório
 * @param clientRequestId opcional; repetir o mesmo id devolve a mesma solicitação
 */
public record RefundRequest(
        @Positive(message = "O valor do estorno deve ser maior que zero.")
        @Digits(integer = 10, fraction = 2, message = "Use no máximo 2 casas decimais.")
        BigDecimal amount,
        @NotBlank(message = "Informe o motivo do estorno.")
        @Size(max = 255)
        String reason,
        UUID clientRequestId
) {
}
