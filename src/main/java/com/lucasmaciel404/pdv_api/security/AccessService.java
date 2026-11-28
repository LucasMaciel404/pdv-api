package com.lucasmaciel404.pdv_api.security;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.exception.ErrorCodes;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.service.subscription.SubscriptionPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * Resolve, no servidor, o usuário autenticado e o seu vínculo com um
 * estabelecimento. Nunca usa papéis ou identificadores enviados pelo cliente.
 */
@Service
@RequiredArgsConstructor
public class AccessService {

    public static final String CODE_SUBSCRIPTION_INACTIVE = "SUBSCRIPTION_INACTIVE";

    private final UserRepository userRepository;
    private final UserEstablishmentRepository userEstablishmentRepository;
    private final EstablishmentSubscriptionRepository subscriptionRepository;
    private final Clock clock;

    /**
     * Exige assinatura operacional (OPERATIONAL ou GRACE) para operações que
     * geram consumo ou alteram o cadastro comercial: abrir comanda, incluir
     * itens e cadastrar/alterar produtos, mesas e cartões.
     *
     * Em RESTRICTED continuam permitidos: consultas, dashboard, pagamento e
     * fechamento de comandas já abertas e gerenciamento da assinatura. Esta
     * verificação vem depois da de papel: as permissões de OWNER e WAITER não
     * mudam.
     */
    public SubscriptionPolicy.SubscriptionState requireOperational(UUID establishmentId) {
        SubscriptionPolicy.SubscriptionState state = subscriptionState(establishmentId);

        if (!state.operational()) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    CODE_SUBSCRIPTION_INACTIVE,
                    "Assinatura do estabelecimento inativa. Consultas e o fechamento de comandas abertas continuam disponíveis."
            );
        }

        return state;
    }

    /** Estado da assinatura do estabelecimento, pelo relógio do servidor. */
    public SubscriptionPolicy.SubscriptionState subscriptionState(UUID establishmentId) {
        return SubscriptionPolicy.evaluate(
                subscriptionRepository.findByEstablishment_Id(establishmentId).orElse(null),
                Instant.now(clock)
        );
    }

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
