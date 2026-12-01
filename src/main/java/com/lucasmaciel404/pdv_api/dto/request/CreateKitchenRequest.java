package com.lucasmaciel404.pdv_api.dto.request;

import jakarta.validation.constraints.Size;

/** Criação da cozinha. Sem nome (corpo vazio ou nome em branco) usa "Cozinha". */
public record CreateKitchenRequest(
        @Size(max = 100, message = "O nome pode ter no máximo 100 caracteres.")
        String name
) {
}
