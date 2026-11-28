package com.lucasmaciel404.pdv_api.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * PUT /establishments/{id}.
 *
 * @param active opcional: ausente mantém o valor atual (antes, ausente
 *               gravava null e o estabelecimento passava a ser tratado como
 *               inativo)
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record UpdateEstablishmentRequest(
        @NotBlank @Size(max = 150) String name,
        Boolean active
) {
}
