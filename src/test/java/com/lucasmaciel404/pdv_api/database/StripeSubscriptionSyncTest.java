package com.lucasmaciel404.pdv_api.database;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.response.MeResponse;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.repository.StripeEventRecordRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.service.MeService;
import com.lucasmaciel404.pdv_api.service.subscription.StripeSubscriptionSyncService;
import com.lucasmaciel404.pdv_api.service.subscription.StripeSubscriptionSyncService.Outcome;
import com.lucasmaciel404.pdv_api.service.subscription.StripeSubscriptionSyncService.SubscriptionSnapshot;
import com.lucasmaciel404.pdv_api.service.subscription.SubscriptionAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Eventos customer.subscription.* aplicados à assinatura do estabelecimento,
 * com o schema das migrações (V1..V3), ddl-auto=validate e relógio do
 * servidor controlado pelo teste.
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "jwt.secret=test-secret-with-at-least-256-bits-0123456789abcdef",
        "jwt.expiration=3600000",
        "stripe.secret-key=sk_test_dummy",
        "stripe.webhook-secret=whsec_dummy",
        "resend.api.key=re_dummy"
})
@Testcontainers(disabledWithoutDocker = true)
class StripeSubscriptionSyncTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    /** Relógio do servidor controlado pelo teste. */
    static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-11-01T00:00:00Z");

        void set(Instant instant) { this.now = instant; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @TestConfiguration
    static class ClockOverride {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }
    }

    static final Instant T0 = Instant.parse("2026-11-01T10:00:00Z");

    @Autowired private StripeSubscriptionSyncService sync;
    @Autowired private EstablishmentSubscriptionRepository subscriptions;
    @Autowired private StripeEventRecordRepository events;
    @Autowired private EstablishmentRepository establishmentRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserEstablishmentRepository userEstablishmentRepository;
    @Autowired private MeService meService;
    @Autowired private MutableClock clock;

    private Establishment establishment;
    private String ownerEmail;
    private String subscriptionId;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        establishment = new Establishment();
        establishment.setName("Bar " + suffix);
        establishment = establishmentRepository.save(establishment);

        UserModel owner = new UserModel();
        owner.setName("Owner");
        owner.setEmail("owner-" + suffix + "@test.com");
        owner.setPassword("not-used");
        owner.setRole(UserRoleEnum.USER);
        owner = userRepository.save(owner);
        ownerEmail = owner.getEmail();

        UserEstablishment link = new UserEstablishment();
        link.setUser(owner);
        link.setEstablishment(establishment);
        link.setRole(UserRoleEnum.OWNER);
        userEstablishmentRepository.save(link);

        subscriptionId = "sub_" + suffix;
    }

    // ---------- carência de 7 dias ----------

    @Test
    void pastDueKeepsTheEstablishmentOperationalForSevenDaysThenRestricts() {
        apply("evt_1", T0, "active");
        assertAccessAt(T0, SubscriptionAccess.OPERATIONAL);

        Instant delinquencyStart = T0.plus(Duration.ofDays(1));
        apply("evt_2", delinquencyStart, "past_due");

        Instant graceEnd = delinquencyStart.plus(Duration.ofDays(7));
        assertThat(row().getPastDueSince()).isEqualTo(delinquencyStart);
        assertAccessAt(delinquencyStart, SubscriptionAccess.GRACE);
        assertAccessAt(graceEnd.minusSeconds(1), SubscriptionAccess.GRACE);
        assertAccessAt(graceEnd, SubscriptionAccess.RESTRICTED);

        // Novas notificações past_due não reiniciam a carência.
        apply("evt_3", delinquencyStart.plus(Duration.ofDays(3)), "past_due");
        assertThat(row().getPastDueSince()).isEqualTo(delinquencyStart);

        // O estado também chega ao Mobile pelo GET /me, com o fim da carência.
        clock.set(delinquencyStart.plus(Duration.ofDays(2)));
        MeResponse.Subscription viaMe = meService.getMe(ownerEmail).establishments().getFirst().subscription();
        assertThat(viaMe.access()).isEqualTo(SubscriptionAccess.GRACE);
        assertThat(viaMe.stripeStatus()).isEqualTo("past_due");
        assertThat(viaMe.graceEndsAt()).isEqualTo(graceEnd);

        // Pagamento regularizado: volta a OPERATIONAL e a inadimplência é encerrada.
        apply("evt_4", graceEnd.plus(Duration.ofDays(1)), "active");
        assertThat(row().getPastDueSince()).isNull();
        assertAccessAt(graceEnd.plus(Duration.ofDays(1)), SubscriptionAccess.OPERATIONAL);
    }

    @Test
    void aNewDelinquencyStartsANewGracePeriod() {
        apply("evt_1", T0, "past_due");
        apply("evt_2", T0.plus(Duration.ofDays(10)), "active");
        Instant second = T0.plus(Duration.ofDays(20));
        apply("evt_3", second, "past_due");

        assertThat(row().getPastDueSince()).isEqualTo(second);
        assertAccessAt(second.plus(Duration.ofDays(6)), SubscriptionAccess.GRACE);
        assertAccessAt(second.plus(Duration.ofDays(7)), SubscriptionAccess.RESTRICTED);
    }

    @Test
    void canceledSubscriptionIsRestricted() {
        apply("evt_1", T0, "active");
        apply("evt_2", T0.plusSeconds(60), "canceled");

        assertAccessAt(T0.plusSeconds(60), SubscriptionAccess.RESTRICTED);
    }

    // ---------- eventos repetidos ----------

    @Test
    void repeatedEventIsProcessedOnlyOnce() {
        assertThat(apply("evt_1", T0, "active")).isEqualTo(Outcome.APPLIED);
        apply("evt_2", T0.plus(Duration.ofDays(1)), "past_due");

        // A Stripe reenvia o evento antigo com o mesmo id.
        assertThat(apply("evt_1", T0, "active")).isEqualTo(Outcome.DUPLICATE);
        assertThat(apply("evt_2", T0.plus(Duration.ofDays(1)), "past_due")).isEqualTo(Outcome.DUPLICATE);

        assertThat(row().getStripeStatus()).isEqualTo("past_due");
        assertThat(row().getPastDueSince()).isEqualTo(T0.plus(Duration.ofDays(1)));
        assertThat(events.findById("evt_1" + subscriptionId)).isPresent();
    }

    // ---------- eventos fora de ordem ----------

    @Test
    void olderEventNeverOverwritesANewerStatus() {
        apply("evt_new", T0.plus(Duration.ofDays(2)), "past_due");

        // Evento "active" criado antes chega depois: ignorado.
        assertThat(apply("evt_old", T0, "active")).isEqualTo(Outcome.IGNORED_OUT_OF_ORDER);

        assertThat(row().getStripeStatus()).isEqualTo("past_due");
        assertThat(row().getPastDueSince()).isEqualTo(T0.plus(Duration.ofDays(2)));
    }

    @Test
    void latePastDueEventMovesTheDelinquencyStartEarlier() {
        apply("evt_active", T0, "active");
        apply("evt_pd_later", T0.plus(Duration.ofDays(3)), "past_due");

        // O primeiro aviso de inadimplência chega atrasado.
        Instant realStart = T0.plus(Duration.ofDays(1));
        assertThat(apply("evt_pd_first", realStart, "past_due")).isEqualTo(Outcome.ADJUSTED);

        assertThat(row().getPastDueSince()).isEqualTo(realStart);
        assertAccessAt(realStart.plus(Duration.ofDays(7)), SubscriptionAccess.RESTRICTED);
    }

    @Test
    void latePastDueEventBeforeTheLastRegularStatusIsIgnored() {
        apply("evt_pd", T0.plus(Duration.ofDays(2)), "past_due");
        apply("evt_active", T0.plus(Duration.ofDays(4)), "active");

        // past_due antigo, anterior à regularização: não volta a inadimplência.
        assertThat(apply("evt_pd_old", T0.plus(Duration.ofDays(1)), "past_due"))
                .isEqualTo(Outcome.IGNORED_OUT_OF_ORDER);

        assertThat(row().getStripeStatus()).isEqualTo("active");
        assertThat(row().getPastDueSince()).isNull();
    }

    @Test
    void lateRegularEventInsideTheDelinquencyPushesItsStartForward() {
        apply("evt_pd_1", T0, "past_due");
        Instant current = T0.plus(Duration.ofDays(5));
        apply("evt_pd_2", current, "past_due");

        // Chega atrasado: a assinatura estava regular no dia 3. A
        // inadimplência atual começou depois disso; o início seguro conhecido
        // é o evento que definiu o status atual.
        assertThat(apply("evt_active_late", T0.plus(Duration.ofDays(3)), "active"))
                .isEqualTo(Outcome.ADJUSTED);

        assertThat(row().getStripeStatus()).isEqualTo("past_due");
        assertThat(row().getPastDueSince()).isEqualTo(current);
    }

    // ---------- associação ----------

    @Test
    void subscriptionWithoutEstablishmentIsNotGuessed() {
        String orphan = "sub_orphan_" + UUID.randomUUID();
        Outcome outcome = sync.apply("evt_orphan_" + orphan, "customer.subscription.updated", T0,
                new SubscriptionSnapshot(orphan, "cus_x", "active", null, false, null));

        assertThat(outcome).isEqualTo(Outcome.UNMAPPED);
        assertThat(subscriptions.findAll())
                .noneMatch(s -> s.getStripeSubscriptionId().equals(orphan));
        assertThat(events.findById("evt_orphan_" + orphan)).map(e -> e.getOutcome()).contains("UNMAPPED");
    }

    // ---------- helpers ----------

    private Outcome apply(String eventId, Instant createdAt, String status) {
        return sync.apply(eventId + subscriptionId, "customer.subscription.updated", createdAt,
                new SubscriptionSnapshot(subscriptionId, "cus_test", status,
                        createdAt.plus(Duration.ofDays(30)), false, establishment.getId().toString()));
    }

    private EstablishmentSubscription row() {
        return subscriptions.findByEstablishment_Id(establishment.getId()).orElseThrow();
    }

    private void assertAccessAt(Instant now, SubscriptionAccess expected) {
        clock.set(now);
        assertThat(meService.getMe(ownerEmail).establishments().getFirst().subscription().access())
                .as("acesso em %s", now)
                .isEqualTo(expected);
    }
}
