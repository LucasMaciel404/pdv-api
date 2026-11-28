package com.lucasmaciel404.pdv_api.database;

import com.lucasmaciel404.pdv_api.controller.StripeWebhookController;
import com.lucasmaciel404.pdv_api.controller.SubscriptionController;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.service.MeService;
import com.lucasmaciel404.pdv_api.service.StripeService;
import com.lucasmaciel404.pdv_api.service.subscription.LegacySubscriptionSyncService;
import com.lucasmaciel404.pdv_api.service.subscription.OwnerSubscriptionSummary;
import com.lucasmaciel404.pdv_api.service.subscription.StripeCheckoutGateway;
import com.lucasmaciel404.pdv_api.service.subscription.StripePlanCatalog;
import com.lucasmaciel404.pdv_api.service.subscription.StripeSubscriptionGateway;
import com.lucasmaciel404.pdv_api.service.subscription.StripeSubscriptionSyncService.SubscriptionSnapshot;
import com.lucasmaciel404.pdv_api.service.subscription.SubscriptionAccess;
import com.lucasmaciel404.pdv_api.service.subscription.SubscriptionPolicy;
import com.stripe.Stripe;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Finalização da T8: planos permitidos, assinatura migrada e sincronização
 * com a Stripe (simulada), e o webhook com eventos assinados de verdade
 * (HMAC com o segredo de teste). Nenhuma chamada real à Stripe.
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "jwt.secret=test-secret-with-at-least-256-bits-0123456789abcdef",
        "jwt.expiration=3600000",
        "stripe.secret-key=sk_test_dummy",
        "stripe.webhook-secret=" + SubscriptionFinalizationTest.WEBHOOK_SECRET,
        "resend.api.key=re_dummy",
        "stripe.plans=MONTHLY:price_monthly,YEARLY:price_yearly"
})
@Testcontainers(disabledWithoutDocker = true)
class SubscriptionFinalizationTest {

    static final String WEBHOOK_SECRET = "whsec_test_secret_for_signed_events";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @MockitoBean private StripeCheckoutGateway checkoutGateway;
    @MockitoBean private StripeSubscriptionGateway subscriptionGateway;

    @Autowired private StripeService stripeService;
    @Autowired private StripeWebhookController webhook;
    @Autowired private SubscriptionController subscriptionController;
    @Autowired private LegacySubscriptionSyncService legacySync;
    @Autowired private OwnerSubscriptionSummary ownerSummary;
    @Autowired private AccessService accessService;
    @Autowired private MeService meService;
    @Autowired private EstablishmentSubscriptionRepository subscriptions;
    @Autowired private UserRepository userRepository;
    @Autowired private EstablishmentRepository establishmentRepository;
    @Autowired private UserEstablishmentRepository links;

    @BeforeEach
    void stripe() {
        when(checkoutGateway.createSubscriptionCheckout(anyString(), anyString(), anyMap()))
                .thenReturn("https://checkout.stripe.test/session");
    }

    // ---------- planos ----------

    @Test
    void checkoutUsesThePriceOfTheRequestedPlan() {
        Shop s = shop();

        stripeService.createCheckoutSession(s.owner.getEmail(), "YEARLY", null, null);

        verify(checkoutGateway).createSubscriptionCheckout(eq(s.owner.getStripeCustomerId()), eq("price_yearly"), anyMap());
    }

    @Test
    void portalWithoutStripeCustomerIs409InsteadOf500() {
        Shop s = shop();
        s.owner.setStripeCustomerId(null);
        userRepository.save(s.owner);

        assertApiCode(() -> stripeService.createPortalSession(s.owner.getEmail()),
                StripeService.CODE_STRIPE_CUSTOMER_MISSING);
    }

    @Test
    void priceIdOutsideTheAllowlistIsRejectedWithoutCallingStripe() {
        Shop s = shop();

        assertApiCode(() -> stripeService.createCheckoutSession(s.owner.getEmail(), null, "price_cheap_hack", null),
                StripePlanCatalog.CODE_PLAN_NOT_ALLOWED);
        assertApiCode(() -> stripeService.createCheckoutSession(s.owner.getEmail(), "ENTERPRISE", null, null),
                StripePlanCatalog.CODE_PLAN_NOT_ALLOWED);

        verify(checkoutGateway, never()).createSubscriptionCheckout(anyString(), anyString(), anyMap());

        // Contrato antigo com priceId permitido continua funcionando.
        stripeService.createCheckoutSession(s.owner.getEmail(), null, "price_monthly", null);
        verify(checkoutGateway).createSubscriptionCheckout(anyString(), eq("price_monthly"), anyMap());
    }

    @Test
    void ownerOfSeveralEstablishmentsMustInformWhichOneWithPlanCode() {
        Shop s = shop();
        establishment(s.owner, "Segundo");

        assertApiCode(() -> stripeService.createCheckoutSession(s.owner.getEmail(), "MONTHLY", null, null),
                "ESTABLISHMENT_CONTEXT_REQUIRED");

        stripeService.createCheckoutSession(s.owner.getEmail(), "MONTHLY", null, s.establishment.getId());
        verify(checkoutGateway).createSubscriptionCheckout(anyString(), eq("price_monthly"), anyMap());
    }

    // ---------- assinatura migrada (V4) ----------

    @Test
    void migratedSubscriptionIsNotPresumedActive() {
        Shop s = shop();
        s.migrated("active");

        var state = accessService.subscriptionState(s.establishment.getId());
        assertThat(state.access()).isEqualTo(SubscriptionAccess.RESTRICTED);
        assertThat(state.stripeStatus()).isEqualTo(SubscriptionPolicy.STATUS_UNVERIFIED);
        assertApiCode(() -> accessService.requireOperational(s.establishment.getId()),
                AccessService.CODE_SUBSCRIPTION_INACTIVE);

        // O indicador antigo do usuário também não autoriza nada.
        s.owner.setSubscriptionActive(true);
        userRepository.save(s.owner);
        assertThat(ownerSummary.hasOperationalSubscription(s.owner)).isFalse();
    }

    @Test
    void migratedSubscriptionIsSynchronizedWithTheRealStripeState() {
        Shop active = shop();
        active.migrated("legacy_inactive");
        stubStripe(active.subscription.getStripeSubscriptionId(), "active", false);

        assertThat(legacySync.sync(active.subscription)).isEqualTo(LegacySubscriptionSyncService.Result.SYNCED);
        assertThat(accessService.subscriptionState(active.establishment.getId()).access())
                .isEqualTo(SubscriptionAccess.OPERATIONAL);
        assertThat(ownerSummary.hasOperationalSubscription(active.owner)).isTrue();

        // past_due na Stripe: carência conta a partir da sincronização.
        Shop pastDue = shop();
        pastDue.migrated("active");
        stubStripe(pastDue.subscription.getStripeSubscriptionId(), "past_due", false);
        Instant before = Instant.now();
        legacySync.sync(pastDue.subscription);
        var state = accessService.subscriptionState(pastDue.establishment.getId());
        assertThat(state.access()).isEqualTo(SubscriptionAccess.GRACE);
        assertThat(state.graceEndsAt()).isAfterOrEqualTo(before.plus(Duration.ofDays(7)).minusSeconds(1));

        // Já confirmada: não consulta de novo.
        assertThat(legacySync.sync(row(active))).isEqualTo(LegacySubscriptionSyncService.Result.ALREADY_VERIFIED);
    }

    @Test
    void failedOrMissingStripeSubscriptionNeverBecomesAConfirmedState() {
        Shop failed = shop();
        failed.migrated("active");
        when(subscriptionGateway.retrieve(failed.subscription.getStripeSubscriptionId()))
                .thenReturn(StripeSubscriptionGateway.Result.failed());

        assertThat(legacySync.sync(failed.subscription)).isEqualTo(LegacySubscriptionSyncService.Result.FAILED);
        assertThat(accessService.subscriptionState(failed.establishment.getId()).stripeStatus())
                .isEqualTo(SubscriptionPolicy.STATUS_UNVERIFIED);

        // Pela rota do OWNER: 502, estado continua não confirmado.
        assertThatThrownBy(() -> subscriptionController.sync(failed.establishment.getId(), auth(failed.owner)))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY));

        Shop missing = shop();
        missing.migrated("active");
        when(subscriptionGateway.retrieve(missing.subscription.getStripeSubscriptionId()))
                .thenReturn(new StripeSubscriptionGateway.Result(StripeSubscriptionGateway.Status.NOT_FOUND, null));
        assertThat(legacySync.sync(missing.subscription)).isEqualTo(LegacySubscriptionSyncService.Result.NOT_FOUND);
        assertThat(accessService.subscriptionState(missing.establishment.getId()).access())
                .isEqualTo(SubscriptionAccess.RESTRICTED);
    }

    @Test
    void onlyTheOwnerCanSynchronizeTheSubscription() {
        Shop s = shop();
        s.migrated("active");
        UserModel waiter = user("waiter");
        link(waiter, s.establishment, UserRoleEnum.WAITER);
        stubStripe(s.subscription.getStripeSubscriptionId(), "active", false);

        assertThatThrownBy(() -> subscriptionController.sync(s.establishment.getId(), auth(waiter)))
                .isInstanceOf(ResponseStatusException.class);

        var response = subscriptionController.sync(s.establishment.getId(), auth(s.owner)).getBody();
        assertThat(response.access()).isEqualTo(SubscriptionAccess.OPERATIONAL);
    }

    // ---------- webhook com eventos assinados ----------

    @Test
    void webhookSyncsStatusPaidPeriodCancellationAndDelinquency() throws Exception {
        Shop s = shop();
        String sub = "sub_" + UUID.randomUUID();
        long base = Instant.now().minusSeconds(3600).getEpochSecond();
        long periodEnd = base + 30L * 24 * 3600;

        assertThat(post(event("evt_1_" + sub, "customer.subscription.created", base,
                subscription(sub, "active", periodEnd, false, s.establishment.getId()))).getStatusCode().value())
                .isEqualTo(200);
        EstablishmentSubscription row = subscriptions.findByEstablishment_Id(s.establishment.getId()).orElseThrow();
        assertThat(row.getStripeStatus()).isEqualTo("active");
        assertThat(row.getCurrentPeriodEnd()).isEqualTo(Instant.ofEpochSecond(periodEnd));
        assertThat(row.isCancelAtPeriodEnd()).isFalse();

        // Cancelamento agendado para o fim do período.
        post(event("evt_2_" + sub, "customer.subscription.updated", base + 60,
                subscription(sub, "active", periodEnd, true, s.establishment.getId())));
        assertThat(row(s).isCancelAtPeriodEnd()).isTrue();
        assertThat(accessService.subscriptionState(s.establishment.getId()).access())
                .isEqualTo(SubscriptionAccess.OPERATIONAL);

        // Inadimplência.
        post(event("evt_3_" + sub, "customer.subscription.updated", base + 120,
                subscription(sub, "past_due", periodEnd, true, s.establishment.getId())));
        assertThat(row(s).getPastDueSince()).isEqualTo(Instant.ofEpochSecond(base + 120));
        assertThat(accessService.subscriptionState(s.establishment.getId()).access())
                .isEqualTo(SubscriptionAccess.GRACE);

        // Evento repetido: 200 e nada muda.
        String repeated = event("evt_3_" + sub, "customer.subscription.updated", base + 120,
                subscription(sub, "past_due", periodEnd, true, s.establishment.getId()));
        assertThat(post(repeated).getStatusCode().value()).isEqualTo(200);
        assertThat(row(s).getPastDueSince()).isEqualTo(Instant.ofEpochSecond(base + 120));

        // Evento antigo chegando depois: ignorado.
        post(event("evt_old_" + sub, "customer.subscription.updated", base + 30,
                subscription(sub, "active", periodEnd, false, s.establishment.getId())));
        assertThat(row(s).getStripeStatus()).isEqualTo("past_due");

        // Cancelada: RESTRICTED.
        post(event("evt_4_" + sub, "customer.subscription.deleted", base + 180,
                subscription(sub, "canceled", periodEnd, false, s.establishment.getId())));
        assertThat(accessService.subscriptionState(s.establishment.getId()).access())
                .isEqualTo(SubscriptionAccess.RESTRICTED);
    }

    @Test
    void webhookRejectsInvalidSignatureAndIgnoresOtherEvents() throws Exception {
        Shop s = shop();
        String payload = event("evt_x", "customer.subscription.updated", Instant.now().getEpochSecond(),
                subscription("sub_x", "active", 0, false, s.establishment.getId()));

        assertThat(webhook.handleWebhook(payload, "t=1,v1=assinatura_invalida").getStatusCode().value())
                .isEqualTo(400);
        assertThat(subscriptions.findByEstablishment_Id(s.establishment.getId())).isEmpty();

        String invoice = "{\"id\":\"evt_inv\",\"object\":\"event\",\"api_version\":\"" + Stripe.API_VERSION
                + "\",\"created\":" + Instant.now().getEpochSecond()
                + ",\"type\":\"invoice.paid\",\"data\":{\"object\":{\"id\":\"in_1\",\"object\":\"invoice\"}}}";
        assertThat(post(invoice).getStatusCode().value()).isEqualTo(200);
    }

    // ---------- helpers ----------

    private org.springframework.http.ResponseEntity<String> post(String payload) throws Exception {
        long timestamp = Instant.now().getEpochSecond();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(
                mac.doFinal((timestamp + "." + payload).getBytes(StandardCharsets.UTF_8)));
        return webhook.handleWebhook(payload, "t=" + timestamp + ",v1=" + signature);
    }

    private static String event(String id, String type, long created, String subscriptionJson) {
        return "{\"id\":\"" + id + "\",\"object\":\"event\",\"api_version\":\"" + Stripe.API_VERSION
                + "\",\"created\":" + created + ",\"type\":\"" + type + "\",\"livemode\":false,"
                + "\"data\":{\"object\":" + subscriptionJson + "}}";
    }

    private static String subscription(String id, String status, long periodEnd, boolean cancelAtPeriodEnd,
                                       UUID establishmentId) {
        return "{\"id\":\"" + id + "\",\"object\":\"subscription\",\"customer\":\"cus_test\",\"status\":\""
                + status + "\",\"current_period_end\":" + periodEnd + ",\"cancel_at_period_end\":"
                + cancelAtPeriodEnd + ",\"metadata\":{\"establishmentId\":\"" + establishmentId + "\"}}";
    }

    private void stubStripe(String subscriptionId, String status, boolean cancelAtPeriodEnd) {
        when(subscriptionGateway.retrieve(subscriptionId)).thenReturn(new StripeSubscriptionGateway.Result(
                StripeSubscriptionGateway.Status.FOUND,
                new SubscriptionSnapshot(subscriptionId, "cus_test", status,
                        Instant.now().plus(Duration.ofDays(30)), cancelAtPeriodEnd, null, null)));
    }

    private EstablishmentSubscription row(Shop s) {
        return subscriptions.findByEstablishment_Id(s.establishment.getId()).orElseThrow();
    }

    private static UsernamePasswordAuthenticationToken auth(UserModel user) {
        return new UsernamePasswordAuthenticationToken(user.getEmail(), null, List.of());
    }

    private static void assertApiCode(Runnable call, String code) {
        assertThatThrownBy(call::run)
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getCode()).isEqualTo(code));
    }

    private UserModel user(String prefix) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UserModel user = new UserModel();
        user.setName(prefix);
        user.setEmail(prefix + "-" + suffix + "@test.com");
        user.setPassword("not-used");
        user.setRole(UserRoleEnum.USER);
        user.setStripeCustomerId("cus_" + suffix);
        return userRepository.save(user);
    }

    private Establishment establishment(UserModel owner, String name) {
        Establishment e = new Establishment();
        e.setName(name);
        e.setDefaultServiceFeePercentage(BigDecimal.TEN);
        e = establishmentRepository.save(e);
        link(owner, e, UserRoleEnum.OWNER);
        return e;
    }

    private void link(UserModel user, Establishment e, UserRoleEnum role) {
        UserEstablishment link = new UserEstablishment();
        link.setUser(user);
        link.setEstablishment(e);
        link.setRole(role);
        links.save(link);
    }

    private Shop shop() {
        Shop s = new Shop();
        s.owner = user("owner");
        s.establishment = establishment(s.owner, "Bar");
        return s;
    }

    class Shop {
        UserModel owner;
        Establishment establishment;
        EstablishmentSubscription subscription;

        /** Como a V4 grava: status antigo e marcador de migração. */
        void migrated(String legacyStatus) {
            EstablishmentSubscription row = new EstablishmentSubscription();
            row.setEstablishment(establishment);
            row.setOwnerUser(owner);
            row.setStripeSubscriptionId("sub_legacy_" + UUID.randomUUID());
            row.setStripeStatus(legacyStatus);
            row.setStatusEventAt(SubscriptionPolicy.MIGRATION_MARKER);
            row.setUpdatedAt(Instant.now());
            subscription = subscriptions.save(row);
        }
    }
}
