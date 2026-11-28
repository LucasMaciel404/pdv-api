package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.response.MeResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.service.subscription.LegacySubscriptionSyncService;
import com.lucasmaciel404.pdv_api.service.subscription.SubscriptionPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/establishments/{establishmentId}/subscription")
@RequiredArgsConstructor
public class SubscriptionController {

    private final AccessService accessService;
    private final EstablishmentSubscriptionRepository subscriptionRepository;
    private final LegacySubscriptionSyncService legacySync;

    /**
     * OWNER: confirma com a Stripe uma assinatura migrada ainda não verificada.
     * Se a Stripe não responder, devolve 502 e o estado continua não confirmado.
     */
    @PostMapping("/sync")
    public ResponseEntity<MeResponse.Subscription> sync(
            @PathVariable UUID establishmentId,
            Authentication authentication
    ) {
        accessService.requireOwner(authentication.getName(), establishmentId);

        EstablishmentSubscription subscription = subscriptionRepository.findByEstablishment_Id(establishmentId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SUBSCRIPTION_NOT_FOUND",
                        "Estabelecimento sem assinatura."));

        LegacySubscriptionSyncService.Result result = legacySync.sync(subscription);
        if (result == LegacySubscriptionSyncService.Result.FAILED) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "STRIPE_UNAVAILABLE",
                    "Não foi possível confirmar a assinatura com a Stripe. Tente novamente.");
        }

        SubscriptionPolicy.SubscriptionState state = accessService.subscriptionState(establishmentId);
        return ResponseEntity.ok(new MeResponse.Subscription(
                state.access(), state.stripeStatus(), state.graceEndsAt(), state.currentPeriodEnd()));
    }
}
