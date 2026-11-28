package com.lucasmaciel404.pdv_api.service.subscription;

import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class SubscriptionPolicyTest {

    static final Instant PAST_DUE_SINCE = Instant.parse("2026-11-01T12:00:00Z");

    @Test
    void pastDueStaysOperationalDuringTheSevenDaysOfGrace() {
        EstablishmentSubscription s = pastDue(PAST_DUE_SINCE);

        assertThat(access(s, PAST_DUE_SINCE)).isEqualTo(SubscriptionAccess.GRACE);
        assertThat(access(s, PAST_DUE_SINCE.plus(Duration.ofDays(3)))).isEqualTo(SubscriptionAccess.GRACE);
        // Último segundo da carência.
        assertThat(access(s, PAST_DUE_SINCE.plus(Duration.ofDays(7)).minusSeconds(1)))
                .isEqualTo(SubscriptionAccess.GRACE);
        assertThat(SubscriptionPolicy.evaluate(s, PAST_DUE_SINCE).operational()).isTrue();
    }

    @Test
    void pastDueBecomesRestrictedExactlyAtTheEndOfTheSevenDays() {
        EstablishmentSubscription s = pastDue(PAST_DUE_SINCE);
        Instant graceEnd = PAST_DUE_SINCE.plus(Duration.ofDays(7));

        var state = SubscriptionPolicy.evaluate(s, graceEnd);
        assertThat(state.access()).isEqualTo(SubscriptionAccess.RESTRICTED);
        assertThat(state.operational()).isFalse();
        assertThat(state.graceEndsAt()).isEqualTo(graceEnd);

        assertThat(access(s, graceEnd.plusSeconds(1))).isEqualTo(SubscriptionAccess.RESTRICTED);
        assertThat(access(s, graceEnd.plus(Duration.ofDays(30)))).isEqualTo(SubscriptionAccess.RESTRICTED);
    }

    @Test
    void pastDueWithoutRecordedStartUsesTheStatusEventTime() {
        EstablishmentSubscription s = pastDue(null);
        s.setStatusEventAt(PAST_DUE_SINCE);

        assertThat(SubscriptionPolicy.evaluate(s, PAST_DUE_SINCE).graceEndsAt())
                .isEqualTo(PAST_DUE_SINCE.plus(Duration.ofDays(7)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"active", "trialing"})
    void regularSubscriptionIsOperational(String status) {
        EstablishmentSubscription s = subscription(status);

        var state = SubscriptionPolicy.evaluate(s, Instant.now());
        assertThat(state.access()).isEqualTo(SubscriptionAccess.OPERATIONAL);
        assertThat(state.graceEndsAt()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"canceled", "unpaid", "incomplete", "incomplete_expired", "paused"})
    void otherStatusesAreRestricted(String status) {
        assertThat(access(subscription(status), Instant.now())).isEqualTo(SubscriptionAccess.RESTRICTED);
    }

    @Test
    void withoutSubscriptionIsRestricted() {
        var state = SubscriptionPolicy.evaluate(null, Instant.now());
        assertThat(state.access()).isEqualTo(SubscriptionAccess.RESTRICTED);
        assertThat(state.stripeStatus()).isEqualTo("none");
    }

    private static SubscriptionAccess access(EstablishmentSubscription s, Instant now) {
        return SubscriptionPolicy.evaluate(s, now).access();
    }

    private static EstablishmentSubscription pastDue(Instant since) {
        EstablishmentSubscription s = subscription("past_due");
        s.setPastDueSince(since);
        return s;
    }

    private static EstablishmentSubscription subscription(String status) {
        EstablishmentSubscription s = new EstablishmentSubscription();
        s.setStripeStatus(status);
        s.setStatusEventAt(PAST_DUE_SINCE);
        return s;
    }
}
