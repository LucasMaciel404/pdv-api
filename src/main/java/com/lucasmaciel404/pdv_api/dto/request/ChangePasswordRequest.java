package com.lucasmaciel404.pdv_api.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Corpo de POST /me/password. A nova senha segue a mesma política do
 * cadastro e da redefinição (mínimo 6 caracteres), com limite de 72 bytes do
 * BCrypt conferido no serviço.
 */
public record ChangePasswordRequest(
        @NotBlank(message = "Informe a senha atual.")
        String currentPassword,

        @NotBlank(message = "Informe a nova senha.")
        @Size(min = 6, max = 72, message = "A nova senha deve ter entre 6 e 72 caracteres.")
        String newPassword
) {
    /** Nunca imprime as senhas (logs, exceções, depuração). */
    @Override
    public String toString() {
        return "ChangePasswordRequest[currentPassword=***, newPassword=***]";
    }
}
