package com.lucasmaciel404.pdv_api.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Conta InfinitePay do estabelecimento (somente OWNER).
 *
 * @param handle    handle da conta InfinitePay (letras, dígitos, "_", "." e "-")
 * @param docNumber CPF ou CNPJ da conta; pontuação é aceita e removida
 */
public record InfinitePayConfigRequest(
        @NotBlank @Size(max = 100) @Pattern(regexp = "[A-Za-z0-9_.-]+",
                message = "use apenas letras, dígitos, sublinhado, ponto e hífen") String handle,
        @NotBlank @Size(max = 20) @Pattern(regexp = "[0-9./-]+",
                message = "use apenas dígitos e pontuação") String docNumber
) {
    @Override
    public String toString() {
        return "InfinitePayConfigRequest[handle=***, docNumber=***]";
    }
}
