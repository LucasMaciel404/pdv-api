package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.service.subscription.SubscriptionAccess;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Usuário autenticado e todos os seus vínculos. O papel vale por
 * estabelecimento: o mesmo usuário pode ser OWNER em um e WAITER em outro.
 */
public record MeResponse(
        UUID id,
        String name,
        String email,
        List<Membership> establishments,
        // Assinatura feita antes do primeiro estabelecimento, ainda não associada.
        Subscription pendingSubscription
) {
    public record Membership(
            UUID establishmentId,
            String establishmentName,
            Boolean establishmentActive,
            UserRoleEnum role,
            Subscription subscription
    ) {}

    /**
     * Estado da assinatura calculado pelo servidor.
     *
     * @param access       OPERATIONAL, GRACE (past_due dentro dos 7 dias) ou RESTRICTED
     * @param stripeStatus status da Stripe, ou "none" sem assinatura
     * @param graceEndsAt  fim da carência quando past_due, senão null
     */
    public record Subscription(
            SubscriptionAccess access,
            String stripeStatus,
            Instant graceEndsAt,
            Instant currentPeriodEnd
    ) {}
}
