package com.lucasmaciel404.pdv_api.dto;

import java.util.UUID;

/**
 * @param establishmentId opcional. Sem ele, o checkout usa o único
 *                        estabelecimento OWNER do usuário ou, se não houver,
 *                        cria uma assinatura pendente de associação.
 */
public record CheckoutRequestDTO(String priceId, UUID establishmentId) {
}
