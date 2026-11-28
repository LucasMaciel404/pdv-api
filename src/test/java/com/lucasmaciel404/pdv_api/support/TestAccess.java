package com.lucasmaciel404.pdv_api.support;

import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.service.EstablishmentJoinRequestService;
import com.lucasmaciel404.pdv_api.service.EstablishmentService;
import com.lucasmaciel404.pdv_api.service.subscription.StripeSubscriptionSyncService;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Monta os serviços de acesso para testes com repositórios simulados. Por
 * padrão todo estabelecimento tem assinatura ativa, para que esses testes
 * continuem verificando apenas papéis e isolamento. Os estados GRACE e
 * RESTRICTED têm testes próprios.
 */
public final class TestAccess {

    private TestAccess() {
    }

    public static EstablishmentSubscriptionRepository activeSubscriptions() {
        EstablishmentSubscription active = new EstablishmentSubscription();
        active.setStripeStatus("active");
        // Data real: Instant.EPOCH é o marcador de assinatura migrada não confirmada.
        active.setStatusEventAt(Instant.parse("2026-01-01T00:00:00Z"));

        EstablishmentSubscriptionRepository repository = mock(EstablishmentSubscriptionRepository.class);
        when(repository.findByEstablishment_Id(any())).thenReturn(Optional.of(active));
        return repository;
    }

    public static AccessService accessService(
            UserRepository userRepository,
            UserEstablishmentRepository userEstablishmentRepository
    ) {
        return new AccessService(userRepository, userEstablishmentRepository, activeSubscriptions(),
                Clock.systemUTC());
    }

    public static EstablishmentService establishmentService(
            EstablishmentRepository establishmentRepository,
            UserEstablishmentRepository userEstablishmentRepository,
            UserRepository userRepository,
            EstablishmentJoinRequestService joinRequestService,
            AccessService accessService
    ) {
        return establishmentService(establishmentRepository, userEstablishmentRepository, userRepository,
                joinRequestService, accessService, mock(EstablishmentSubscriptionRepository.class));
    }

    /** Com o repositório de assinaturas do teste (ex.: assinatura pendente do dono). */
    public static EstablishmentService establishmentService(
            EstablishmentRepository establishmentRepository,
            UserEstablishmentRepository userEstablishmentRepository,
            UserRepository userRepository,
            EstablishmentJoinRequestService joinRequestService,
            AccessService accessService,
            EstablishmentSubscriptionRepository subscriptionRepository
    ) {
        return new EstablishmentService(
                establishmentRepository,
                userEstablishmentRepository,
                userRepository,
                joinRequestService,
                accessService,
                subscriptionRepository,
                mock(StripeSubscriptionSyncService.class),
                Clock.systemUTC()
        );
    }

    /** Assinatura pendente ativa, para o dono criar o primeiro estabelecimento. */
    public static EstablishmentSubscription activePending() {
        EstablishmentSubscription pending = new EstablishmentSubscription();
        pending.setStripeStatus("active");
        pending.setStatusEventAt(Instant.parse("2026-01-01T00:00:00Z"));
        return pending;
    }
}
