package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;

import java.util.UUID;

/**
 * Membro (vínculo) do estabelecimento. Nunca traz senha, token, dados da
 * Stripe nem o papel global do usuário.
 *
 * @param userId     id do usuário (o mesmo do /me e das solicitações de entrada)
 * @param role       papel no estabelecimento
 * @param userActive conta do usuário ativa na plataforma; o vínculo em si
 *                   não tem estado próprio no modelo atual
 */
public record EstablishmentMemberResponse(
        UUID userId,
        String name,
        String email,
        UserRoleEnum role,
        boolean userActive
) {
}
