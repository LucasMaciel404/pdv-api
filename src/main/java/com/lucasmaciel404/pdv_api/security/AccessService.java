package com.lucasmaciel404.pdv_api.security;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.exception.ErrorCodes;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/**
 * Resolve, no servidor, o usuário autenticado e o seu vínculo com um
 * estabelecimento. Nunca usa papéis ou identificadores enviados pelo cliente.
 */
@Service
@RequiredArgsConstructor
public class AccessService {

    private final UserRepository userRepository;
    private final UserEstablishmentRepository userEstablishmentRepository;

    public UserModel requireAuthenticatedUser(String email) {
        UserModel user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.UNAUTHORIZED,
                        ErrorCodes.UNAUTHENTICATED,
                        "Usuário autenticado não encontrado"
                ));

        if (!Boolean.TRUE.equals(user.getActive())) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    ErrorCodes.USER_INACTIVE,
                    "Usuário inativo"
            );
        }

        return user;
    }

    public UserEstablishment requireMembership(
            String email,
            UUID establishmentId
    ) {
        UserModel user = requireAuthenticatedUser(email);

        return userEstablishmentRepository
                .findByUser_IdAndEstablishment_Id(user.getId(), establishmentId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Você não possui acesso a este estabelecimento"
                ));
    }

    public UserEstablishment requireOwner(
            String email,
            UUID establishmentId
    ) {
        UserEstablishment membership = requireMembership(email, establishmentId);

        if (membership.getRole() != UserRoleEnum.OWNER) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Somente o proprietário pode executar esta operação"
            );
        }

        return membership;
    }
}
