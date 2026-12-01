package com.lucasmaciel404.pdv_api.dto.enums.model;

import java.util.EnumSet;
import java.util.Set;

/**
 * Estado de produção de um ticket da cozinha. As transições são validadas
 * somente pelo Backend.
 *
 * <ul>
 *   <li>RECEIVED → IN_PREPARATION</li>
 *   <li>RECEIVED → READY (preparo imediato)</li>
 *   <li>IN_PREPARATION → READY</li>
 *   <li>RECEIVED | IN_PREPARATION → CANCELED (somente pelo cancelamento da comanda)</li>
 * </ul>
 *
 * READY e CANCELED são finais.
 */
public enum KitchenTicketStatusEnum {
    RECEIVED,
    IN_PREPARATION,
    READY,
    CANCELED;

    /** Estados ainda em produção (a fila ativa da cozinha). */
    public static final Set<KitchenTicketStatusEnum> ACTIVE = EnumSet.of(RECEIVED, IN_PREPARATION);

    /** Destinos que a cozinha pode escolher pela API. */
    public static final Set<KitchenTicketStatusEnum> KITCHEN_TARGETS = EnumSet.of(IN_PREPARATION, READY);

    public boolean isFinal() {
        return this == READY || this == CANCELED;
    }

    /** Transição permitida pela cozinha (OWNER ou KITCHEN). */
    public boolean canMoveTo(KitchenTicketStatusEnum target) {
        return switch (this) {
            case RECEIVED -> target == IN_PREPARATION || target == READY;
            case IN_PREPARATION -> target == READY;
            case READY, CANCELED -> false;
        };
    }
}
