package com.lucasmaciel404.pdv_api.dto;

import java.util.UUID;

/**
 * @param plan            código do plano (ex.: MONTHLY). O Backend resolve o
 *                        priceId pela lista permitida.
 * @param priceId         contrato antigo, mantido na transição: aceito só se
 *                        estiver na lista permitida
 * @param establishmentId estabelecimento assinado. Obrigatório para quem é
 *                        OWNER de vários; opcional com um único; ausente
 *                        sem estabelecimento (assinatura pendente)
 */
public record CheckoutRequestDTO(String plan, String priceId, UUID establishmentId) {
}
