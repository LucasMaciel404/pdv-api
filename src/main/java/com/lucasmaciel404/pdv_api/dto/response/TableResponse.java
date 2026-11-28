package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.TableStatusEnum;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * @param status      legado, derivado da ocupação: OPEN = livre, CLOSED = com
 *                    comanda aberta (mesmo significado que o fluxo de pedidos
 *                    já produzia)
 * @param cardId      cartão da comanda aberta nesta mesa, ou null se livre
 * @param occupied    true quando existe comanda aberta na mesa
 * @param openOrderId comanda aberta na mesa, ou null se livre
 */
public record TableResponse(
        UUID id,
        Integer number,
        TableStatusEnum status,
        LocalDateTime createdAt,
        UUID establishmentId,
        UUID cardId,
        Boolean active,
        Boolean occupied,
        UUID openOrderId
) {}
