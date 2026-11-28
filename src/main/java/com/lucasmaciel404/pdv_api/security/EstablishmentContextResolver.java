package com.lucasmaciel404.pdv_api.security;

import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Resolve em qual estabelecimento uma rota legada está operando, já que
 * essas rotas não recebem o estabelecimento no path.
 *
 * <ul>
 *   <li>Com o header {@value #HEADER}: usa o estabelecimento informado,
 *   desde que o usuário autenticado tenha vínculo com ele.</li>
 *   <li>Sem o header e com um único vínculo: usa esse vínculo.</li>
 *   <li>Sem o header e com vários vínculos: 400
 *   {@code ESTABLISHMENT_CONTEXT_REQUIRED}. Nunca escolhe um estabelecimento
 *   por conta própria.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class EstablishmentContextResolver {

    public static final String HEADER = "X-Establishment-Id";

    public static final String CODE_CONTEXT_REQUIRED = "ESTABLISHMENT_CONTEXT_REQUIRED";
    public static final String CODE_INVALID_ESTABLISHMENT_ID = "INVALID_ESTABLISHMENT_ID";
    public static final String CODE_MEMBERSHIP_REQUIRED = "MEMBERSHIP_REQUIRED";

    private final AccessService accessService;
    private final UserEstablishmentRepository userEstablishmentRepository;

    /**
     * @param email               usuário autenticado (vem do token)
     * @param establishmentHeader valor do header {@value #HEADER}, ou null
     * @return o vínculo do usuário com o estabelecimento selecionado
     */
    public UserEstablishment resolve(String email, String establishmentHeader) {
        UserModel user = accessService.requireAuthenticatedUser(email);

        if (establishmentHeader != null && !establishmentHeader.isBlank()) {
            UUID establishmentId = parse(establishmentHeader);

            return userEstablishmentRepository
                    .findByUser_IdAndEstablishment_Id(user.getId(), establishmentId)
                    .orElseThrow(() -> new ApiException(
                            HttpStatus.FORBIDDEN,
                            CODE_MEMBERSHIP_REQUIRED,
                            "Você não possui acesso a este estabelecimento"
                    ));
        }

        List<UserEstablishment> memberships =
                userEstablishmentRepository.findAllByUser_Id(user.getId());

        if (memberships.isEmpty()) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    CODE_MEMBERSHIP_REQUIRED,
                    "Usuário não possui vínculo com um estabelecimento"
            );
        }

        if (memberships.size() > 1) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    CODE_CONTEXT_REQUIRED,
                    "Informe o estabelecimento no header " + HEADER
            );
        }

        return memberships.get(0);
    }

    private UUID parse(String value) {
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException e) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    CODE_INVALID_ESTABLISHMENT_ID,
                    "O header " + HEADER + " deve conter um UUID válido"
            );
        }
    }
}
