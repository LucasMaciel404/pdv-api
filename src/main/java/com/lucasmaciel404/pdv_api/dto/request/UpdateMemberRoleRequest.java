package com.lucasmaciel404.pdv_api.dto.request;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import jakarta.validation.constraints.NotNull;

/**
 * Corpo de PATCH /establishments/{establishmentId}/members/{userId}/role.
 *
 * @param role novo papel no estabelecimento: OWNER ou WAITER (USER é recusado)
 */
public record UpdateMemberRoleRequest(
        @NotNull(message = "Informe o papel (OWNER ou WAITER).")
        UserRoleEnum role
) {
}
