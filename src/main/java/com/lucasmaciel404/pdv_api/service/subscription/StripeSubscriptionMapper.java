package com.lucasmaciel404.pdv_api.service.subscription;

import com.stripe.model.Subscription;

import java.time.Instant;

/** Converte a assinatura da Stripe nos dados usados pela sincronização. */
public final class StripeSubscriptionMapper {

    private StripeSubscriptionMapper() {
    }

    public static StripeSubscriptionSyncService.SubscriptionSnapshot snapshotOf(Subscription subscription) {
        return new StripeSubscriptionSyncService.SubscriptionSnapshot(
                subscription.getId(),
                subscription.getCustomer(),
                subscription.getStatus(),
                subscription.getCurrentPeriodEnd() != null
                        ? Instant.ofEpochSecond(subscription.getCurrentPeriodEnd())
                        : null,
                Boolean.TRUE.equals(subscription.getCancelAtPeriodEnd()),
                subscription.getMetadata() != null
                        ? subscription.getMetadata().get(StripeSubscriptionSyncService.METADATA_ESTABLISHMENT_ID)
                        : null,
                subscription.getMetadata() != null
                        ? subscription.getMetadata().get(StripeSubscriptionSyncService.METADATA_USER_ID)
                        : null
        );
    }
}
