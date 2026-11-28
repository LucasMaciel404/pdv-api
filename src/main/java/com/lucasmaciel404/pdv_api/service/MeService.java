package com.lucasmaciel404.pdv_api.service;

import com.lucasmaciel404.pdv_api.dto.response.MeResponse;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.service.subscription.SubscriptionPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
public class MeService {

    private final AccessService accessService;
    private final UserEstablishmentRepository userEstablishmentRepository;
    private final EstablishmentSubscriptionRepository subscriptionRepository;
    private final Clock clock;

    @Transactional(readOnly = true)
    public MeResponse getMe(String email) {
        UserModel user = accessService.requireAuthenticatedUser(email);
        Instant now = Instant.now(clock);

        List<MeResponse.Membership> memberships = userEstablishmentRepository
                .findAllByUser_Id(user.getId())
                .stream()
                .map(link -> {
                    Establishment establishment = link.getEstablishment();
                    SubscriptionPolicy.SubscriptionState state = SubscriptionPolicy.evaluate(
                            subscriptionRepository.findByEstablishment_Id(establishment.getId()).orElse(null),
                            now
                    );
                    return new MeResponse.Membership(
                            establishment.getId(),
                            establishment.getName(),
                            establishment.getActive(),
                            link.getRole(),
                            new MeResponse.Subscription(
                                    state.access(),
                                    state.stripeStatus(),
                                    state.graceEndsAt(),
                                    state.currentPeriodEnd()
                            )
                    );
                })
                .sorted(Comparator.comparing(
                        MeResponse.Membership::establishmentName,
                        Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)
                ))
                .toList();

        MeResponse.Subscription pending = subscriptionRepository
                .findByOwnerUser_IdAndEstablishmentIsNull(user.getId()).stream()
                .max(Comparator.comparing(EstablishmentSubscription::getStatusEventAt))
                .map(s -> SubscriptionPolicy.evaluate(s, now))
                .map(state -> new MeResponse.Subscription(
                        state.access(), state.stripeStatus(), state.graceEndsAt(), state.currentPeriodEnd()))
                .orElse(null);

        return new MeResponse(
                user.getId(),
                user.getName(),
                user.getEmail(),
                memberships,
                pending
        );
    }
}
