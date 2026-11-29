package com.lucasmaciel404.pdv_api.dto.response;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Configuração da taxa de serviço do estabelecimento.
 *
 * @param serviceFeePercentage percentual aplicado às comandas abertas a partir
 *                             de agora (0 a 100, 2 casas). Comandas já abertas
 *                             guardam o próprio percentual e não mudam.
 */
public record ServiceFeeConfigResponse(
        UUID establishmentId,
        BigDecimal serviceFeePercentage
) {
}
