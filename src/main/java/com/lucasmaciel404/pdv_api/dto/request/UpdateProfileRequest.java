package com.lucasmaciel404.pdv_api.dto.request;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Corpo de PATCH /me. Único campo editável: {@code name}.
 *
 * <ul>
 *   <li>{@code email}: aceito só se igual ao atual (o Mobile pode reenviar o
 *       perfil inteiro); um e-mail diferente é recusado, porque o projeto não
 *       tem verificação de e-mail e o JWT identifica o usuário pelo e-mail.</li>
 *   <li>Qualquer outro campo (papel, ativo, vínculos, senha, id...) é
 *       guardado em {@link #getOtherFields()} e recusado pelo serviço: nunca
 *       é ignorado em silêncio nem aplicado.</li>
 * </ul>
 */
@Getter
@Setter
@NoArgsConstructor
public class UpdateProfileRequest {

    @NotBlank(message = "Informe o nome.")
    @Size(max = 100, message = "O nome pode ter no máximo 100 caracteres.")
    private String name;

    private String email;

    private final Map<String, Object> otherFields = new LinkedHashMap<>();

    @JsonAnySetter
    public void putOtherField(String field, Object value) {
        otherFields.put(field, value);
    }
}
