package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;

import java.util.List;
import java.util.UUID;

/**
 * Usuário autenticado e todos os seus vínculos. O papel vale por
 * estabelecimento: o mesmo usuário pode ser OWNER em um e WAITER em outro.
 */
public record MeResponse(
        UUID id,
        String name,
        String email,
        List<Membership> establishments
) {
    public record Membership(
            UUID establishmentId,
            String establishmentName,
            Boolean establishmentActive,
            UserRoleEnum role
    ) {}
}
