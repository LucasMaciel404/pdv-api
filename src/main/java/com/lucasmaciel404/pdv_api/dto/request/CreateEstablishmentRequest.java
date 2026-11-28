package com.lucasmaciel404.pdv_api.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * POST /establishments. Campos antigos que o Mobile ainda envia (id, active)
 * são ignorados: o id é gerado pelo servidor e o estabelecimento nasce ativo.
 *
 * @param defaultServiceFeePercentage taxa de serviço padrão em % (0 a 100);
 *                                    ausente = 0
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CreateEstablishmentRequest(
        @NotBlank @Size(max = 150) String name,
        @DecimalMin("0.00") @DecimalMax("100.00") @Digits(integer = 3, fraction = 2)
        BigDecimal defaultServiceFeePercentage
) {
}
