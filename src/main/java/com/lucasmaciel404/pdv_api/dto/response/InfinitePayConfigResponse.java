package com.lucasmaciel404.pdv_api.dto.response;

import java.time.Instant;
import java.util.UUID;

/** Consulta da configuração InfinitePay: o documento vem sempre mascarado. */
public record InfinitePayConfigResponse(
        UUID id,
        UUID establishmentId,
        String handle,
        String docNumberMasked,
        boolean active,
        String updatedByName,
        Instant createdAt,
        Instant updatedAt
) {
}
