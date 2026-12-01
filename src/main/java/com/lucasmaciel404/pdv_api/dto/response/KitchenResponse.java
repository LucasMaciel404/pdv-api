package com.lucasmaciel404.pdv_api.dto.response;

import java.time.Instant;
import java.util.UUID;

/** Cozinha do estabelecimento (no máximo uma). */
public record KitchenResponse(
        UUID id,
        UUID establishmentId,
        String name,
        Instant createdAt
) {
}
