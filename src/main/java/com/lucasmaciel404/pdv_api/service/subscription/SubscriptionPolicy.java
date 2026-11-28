package com.lucasmaciel404.pdv_api.service.subscription;

import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;

import java.time.Duration;
import java.time.Instant;
import java.util.Set;

/**
 * Estado operacional de um estabelecimento a partir da assinatura.
 *
 * <ul>
 *   <li>{@code active} ou {@code trialing}: OPERATIONAL.</li>
 *   <li>{@code past_due}: GRACE durante 7 dias contados do início da
 *   inadimplência ({@code pastDueSince}); a partir do 7º dia completo,
 *   RESTRICTED. O limite é exclusivo: em {@code pastDueSince + 7 dias} o
 *   estado já é RESTRICTED.</li>
 *   <li>Qualquer outro status, ou sem assinatura: RESTRICTED.</li>
 * </ul>
 *
 * O instante {@code now} é sempre o relógio do servidor.
 */
public final class SubscriptionPolicy {

    public static final Duration GRACE_PERIOD = Duration.ofDays(7);

    public static final String STATUS_NONE = "none";

    private static final Set<String> OPERATIONAL_STATUSES = Set.of("active", "trialing");
    private static final String PAST_DUE = "past_due";

    private SubscriptionPolicy() {
    }

    public static SubscriptionState evaluate(EstablishmentSubscription subscription, Instant now) {
        if (subscription == null) {
            return new SubscriptionState(SubscriptionAccess.RESTRICTED, STATUS_NONE, null, null);
        }

        String status = subscription.getStripeStatus();

        if (OPERATIONAL_STATUSES.contains(status)) {
            return new SubscriptionState(SubscriptionAccess.OPERATIONAL, status, null,
                    subscription.getCurrentPeriodEnd());
        }

        if (PAST_DUE.equals(status)) {
            Instant since = subscription.getPastDueSince() != null
                    ? subscription.getPastDueSince()
                    : subscription.getStatusEventAt();
            Instant graceEndsAt = since.plus(GRACE_PERIOD);

            SubscriptionAccess access = now.isBefore(graceEndsAt)
                    ? SubscriptionAccess.GRACE
                    : SubscriptionAccess.RESTRICTED;

            return new SubscriptionState(access, status, graceEndsAt, subscription.getCurrentPeriodEnd());
        }

        return new SubscriptionState(SubscriptionAccess.RESTRICTED, status, null,
                subscription.getCurrentPeriodEnd());
    }

    /** Estado calculado para exibição e para as regras de acesso. */
    public record SubscriptionState(
            SubscriptionAccess access,
            String stripeStatus,
            Instant graceEndsAt,
            Instant currentPeriodEnd
    ) {
        public boolean operational() {
            return access != SubscriptionAccess.RESTRICTED;
        }
    }
}
