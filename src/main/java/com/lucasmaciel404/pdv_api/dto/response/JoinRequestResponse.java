package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.JoinRequestStatus;
import com.lucasmaciel404.pdv_api.model.EstablishmentJoinRequest;

import java.util.UUID;

/**
 * Mesmo formato JSON que a entidade EstablishmentJoinRequest tinha quando era
 * devolvida diretamente: id, establishmentId, userId e status.
 */
public record JoinRequestResponse(
        UUID id,
        UUID establishmentId,
        UUID userId,
        JoinRequestStatus status
) {
    public static JoinRequestResponse from(EstablishmentJoinRequest request) {
        return new JoinRequestResponse(
                request.getId(),
                request.getEstablishmentId(),
                request.getUserId(),
                request.getStatus()
        );
    }
}
