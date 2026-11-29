package com.lucasmaciel404.pdv_api.dto.request;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/**
 * Corpo de PUT /establishments/{establishmentId}/service-fee.
 *
 * @param serviceFeePercentage percentual da taxa de serviço, de 0 a 100, com
 *                             até 2 casas decimais (mesma precisão de
 *                             {@code establishments.default_service_fee_percentage},
 *                             numeric(5,2)). 0 desativa a cobrança.
 */
public record ServiceFeeConfigRequest(
        @NotNull(message = "Informe o percentual da taxa de serviço.")
        @DecimalMin(value = "0.00", message = "O percentual não pode ser negativo.")
        @DecimalMax(value = "100.00", message = "O percentual não pode passar de 100.")
        @Digits(integer = 3, fraction = 2, message = "Use no máximo 2 casas decimais.")
        BigDecimal serviceFeePercentage
) {
}
