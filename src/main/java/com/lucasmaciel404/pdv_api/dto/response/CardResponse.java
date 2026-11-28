package com.lucasmaciel404.pdv_api.dto.response;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Cartão NFC (GET/POST /card). Sem relacionamentos JPA: o estabelecimento
 * vem só pelo id. {@code id}, {@code cardCode} e {@code active} são os
 * campos que o Mobile usa.
 */
public record CardResponse(
        UUID id,
        String cardCode,
        Boolean active,
        LocalDateTime createdAt,
        UUID establishmentId
) {
}
