package com.lucasmaciel404.pdv_api.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Registra que o estorno não foi realizado (somente OWNER). O motivo é obrigatório. */
public record FailRefundRequest(
        @NotBlank(message = "Informe por que o estorno não foi realizado.")
        @Size(max = 255)
        String reason
) {
}
