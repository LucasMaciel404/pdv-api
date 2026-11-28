package com.lucasmaciel404.pdv_api.database;

import com.lucasmaciel404.pdv_api.dto.PedidoDTO;
import com.lucasmaciel404.pdv_api.dto.enums.model.TableStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.request.CardRequest;
import com.lucasmaciel404.pdv_api.dto.request.ProductRequest;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.CardModel;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.ProductModel;
import com.lucasmaciel404.pdv_api.model.TableModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.CardRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.repository.ProductRepository;
import com.lucasmaciel404.pdv_api.repository.TableRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.service.CardService;
import com.lucasmaciel404.pdv_api.service.DashboardService;
import com.lucasmaciel404.pdv_api.service.EstablishmentService;
import com.lucasmaciel404.pdv_api.service.MeService;
import com.lucasmaciel404.pdv_api.service.OrderService;
import com.lucasmaciel404.pdv_api.service.ProductService;
import com.lucasmaciel404.pdv_api.service.StripeService;
import com.lucasmaciel404.pdv_api.service.TableService;
import com.lucasmaciel404.pdv_api.service.subscription.StripeCheckoutGateway;
import com.lucasmaciel404.pdv_api.service.subscription.StripeSubscriptionSyncService;
import com.lucasmaciel404.pdv_api.service.subscription.StripeSubscriptionSyncService.Outcome;
import com.lucasmaciel404.pdv_api.service.subscription.StripeSubscriptionSyncService.SubscriptionSnapshot;
import com.lucasmaciel404.pdv_api.service.subscription.SubscriptionAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Restrições por assinatura (ACTIVE, GRACE, RESTRICTED) para OWNER e WAITER,
 * checkout e associação de assinaturas, em PostgreSQL 16.15 descartável com
 * as migrações e ddl-auto=validate. A Stripe é simulada pelo gateway.
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "jwt.secret=test-secret-with-at-least-256-bits-0123456789abcdef",
        "jwt.expiration=3600000",
        "stripe.secret-key=sk_test_dummy",
        "stripe.webhook-secret=whsec_dummy",
        "resend.api.key=re_dummy",
        "stripe.plans=MONTHLY:price_monthly,YEARLY:price_yearly"
})
@Testcontainers(disabledWithoutDocker = true)
class SubscriptionRestrictionsAndCheckoutTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @MockitoBean private StripeCheckoutGateway checkoutGateway;

    @Autowired private OrderService orderService;
    @Autowired private com.lucasmaciel404.pdv_api.service.payment.OrderPaymentService paymentService;
    @Autowired private ProductService productService;
    @Autowired private TableService tableService;
    @Autowired private CardService cardService;
    @Autowired private DashboardService dashboardService;
    @Autowired private StripeService stripeService;
    @Autowired private EstablishmentService establishmentService;
    @Autowired private MeService meService;
    @Autowired private StripeSubscriptionSyncService sync;
    @Autowired private EstablishmentSubscriptionRepository subscriptions;
    @Autowired private UserRepository userRepository;
    @Autowired private EstablishmentRepository establishmentRepository;
    @Autowired private UserEstablishmentRepository links;
    @Autowired private TableRepository tableRepository;
    @Autowired private CardRepository cardRepository;
    @Autowired private ProductRepository productRepository;

    @BeforeEach
    void stripe() {
        when(checkoutGateway.createSubscriptionCheckout(anyString(), anyString(), anyMap()))
                .thenReturn("https://checkout.stripe.test/session");
    }

    // ---------- ACTIVE e GRACE: tudo liberado ----------

    @Test
    void activeAndGraceAllowEveryOperationForOwnerAndWaiter() {
        for (String state : List.of("active", "grace")) {
            Shop s = shop(state);

            OrderModel byWaiter = s.addItems(s.waiterEmail, s.card1, s.table1);
            OrderModel byOwner = s.addItems(s.ownerEmail, s.card2, s.table2);
            assertThat(byWaiter.getId()).isNotNull();
            assertThat(byOwner.getId()).isNotNull();

            productService.createProduct(s.productRequest(), s.ownerEmail);
            tableService.create(10, s.establishment.getId(), s.ownerEmail);
            cardService.createCard(new CardRequest("NEW-" + UUID.randomUUID(), true, s.establishment.getId()), s.ownerEmail);
        }
    }

    // ---------- RESTRICTED ----------

    @Test
    void restrictedBlocksNewOrdersAndNewItemsForOwnerAndWaiter() {
        Shop s = shop("active");
        OrderModel open = s.addItems(s.waiterEmail, s.card1, s.table1);
        s.restrict();

        for (String email : List.of(s.ownerEmail, s.waiterEmail)) {
            // Nova comanda.
            assertSubscriptionInactive(() -> s.addItems(email, s.card2, s.table2));
            assertSubscriptionInactive(() ->
                    orderService.createOrderByCardId(s.card2.getCardCode(), s.table2.getId(), email, null));
            // Novos itens, mesmo na comanda já aberta.
            assertSubscriptionInactive(() -> s.addItems(email, s.card1, s.table1));
        }

        assertThat(open.getStatus().name()).isEqualTo("OPEN");
    }

    @Test
    void restrictedKeepsQueriesAndClosingOfOpenOrders() {
        Shop s = shop("active");
        OrderModel open = s.addItems(s.waiterEmail, s.card1, s.table1);
        OrderModel second = s.addItems(s.ownerEmail, s.card2, s.table2);
        s.restrict();

        // Consultas.
        assertThat(orderService.getOrderByCardId(s.card1.getCardCode(), s.waiterEmail, null).orderId())
                .isEqualTo(open.getId().toString());
        assertThat(productService.getAllProducts(s.waiterEmail, null)).isNotEmpty();
        assertThat(tableService.findByEstablishmentId(s.establishment.getId(), s.waiterEmail)).hasSize(2);
        assertThat(dashboardService.getDashboard(s.establishment.getId(), "7d", s.ownerEmail)).isNotNull();

        // Pagamento (dinheiro) e fechamento das comandas já abertas, por WAITER e por OWNER.
        paymentService.registerCash(open.getId(), new com.lucasmaciel404.pdv_api.dto.request.CashPaymentRequest(null, new java.math.BigDecimal("1000.00"), null), s.waiterEmail, null);
        paymentService.registerCash(second.getId(), new com.lucasmaciel404.pdv_api.dto.request.CashPaymentRequest(null, new java.math.BigDecimal("1000.00"), null), s.ownerEmail, null);
        orderService.closeByOrderId(open.getId(), s.waiterEmail, null);
        orderService.closeByOrderId(second.getId(), s.ownerEmail, null);
    }

    @Test
    void restrictedBlocksCatalogChangesButKeepsRolePermissions() {
        Shop s = shop("restricted");
        UUID est = s.establishment.getId();

        // OWNER: bloqueado pela assinatura.
        assertSubscriptionInactive(() -> productService.createProduct(s.productRequest(), s.ownerEmail));
        assertSubscriptionInactive(() -> productService.updateProduct(s.product.getId(), s.productRequest(), s.ownerEmail));
        assertSubscriptionInactive(() -> productService.deleteProduct(s.product.getId(), s.ownerEmail, null));
        assertSubscriptionInactive(() -> tableService.create(10, est, s.ownerEmail));
        assertSubscriptionInactive(() -> tableService.update(s.table1.getId(), 11, s.ownerEmail));
        assertSubscriptionInactive(() -> tableService.delete(s.table2.getId(), s.ownerEmail));
        assertSubscriptionInactive(() -> cardService.createCard(new CardRequest("X-" + UUID.randomUUID(), true, est), s.ownerEmail));
        assertSubscriptionInactive(() -> cardService.deleteCard(s.card2.getId(), s.ownerEmail, null));

        // WAITER: continua recebendo a recusa por papel, antes da assinatura.
        assertThatThrownBy(() -> productService.createProduct(s.productRequest(), s.waiterEmail))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> tableService.create(10, est, s.waiterEmail))
                .isInstanceOf(ResponseStatusException.class);

        assertThat(productRepository.findById(s.product.getId()).orElseThrow().getActive()).isTrue();
        assertThat(tableRepository.findById(s.table2.getId()).orElseThrow().getActive()).isTrue();
    }

    @Test
    void graceEndsExactlyAfterSevenDays() {
        Shop insideGrace = shop("active");
        insideGrace.pastDueSince(Instant.now().minus(Duration.ofDays(7)).plusSeconds(60));
        insideGrace.addItems(insideGrace.waiterEmail, insideGrace.card1, insideGrace.table1);

        Shop afterGrace = shop("active");
        afterGrace.pastDueSince(Instant.now().minus(Duration.ofDays(7)).minusSeconds(1));
        assertSubscriptionInactive(() -> afterGrace.addItems(afterGrace.waiterEmail, afterGrace.card1, afterGrace.table1));
    }

    @Test
    void restrictedStillAllowsManagingTheSubscription() {
        Shop s = shop("restricted");

        String url = stripeService.createCheckoutSession(s.ownerEmail, null, "price_monthly", s.establishment.getId());

        assertThat(url).startsWith("https://checkout.stripe.test");
    }

    // ---------- checkout ----------

    @Test
    void checkoutSendsTheEstablishmentWhenTheOwnerHasOne() {
        Shop s = shop("none");

        stripeService.createCheckoutSession(s.ownerEmail, null, "price_monthly", null);

        Map<String, String> metadata = capturedMetadata();
        assertThat(metadata).containsEntry("establishmentId", s.establishment.getId().toString())
                .containsEntry("userId", s.owner.getId().toString());
    }

    @Test
    void checkoutRules() {
        Shop a = shop("none");
        Shop b = shop("none");

        // WAITER não assina pelo estabelecimento.
        assertThatThrownBy(() -> stripeService.createCheckoutSession(a.waiterEmail, null, "price_monthly", a.establishment.getId()))
                .isInstanceOf(ResponseStatusException.class);
        // OWNER de A não assina por B.
        assertThatThrownBy(() -> stripeService.createCheckoutSession(a.ownerEmail, null, "price_monthly", b.establishment.getId()))
                .isInstanceOf(ResponseStatusException.class);
        // Estabelecimento já com assinatura operacional.
        Shop active = shop("active");
        assertApiCode(() -> stripeService.createCheckoutSession(active.ownerEmail, null, "price_monthly", null),
                StripeService.CODE_SUBSCRIPTION_ALREADY_ACTIVE);

        // Dono de dois estabelecimentos precisa informar qual.
        Establishment second = establishment(a.owner, "Segundo");
        assertApiCode(() -> stripeService.createCheckoutSession(a.ownerEmail, null, "price_monthly", null),
                "ESTABLISHMENT_CONTEXT_REQUIRED");
        clearInvocations(checkoutGateway);
        stripeService.createCheckoutSession(a.ownerEmail, null, "price_monthly", second.getId());
        assertThat(capturedMetadata()).containsEntry("establishmentId", second.getId().toString());
    }

    // ---------- assinatura antes do primeiro estabelecimento ----------

    @Test
    void subscriptionBeforeTheFirstEstablishmentIsPendingThenAttached() {
        UserModel owner = user("founder");

        // Checkout sem estabelecimento: só o dono no metadata.
        stripeService.createCheckoutSession(owner.getEmail(), null, "price_monthly", null);
        assertThat(capturedMetadata()).containsOnlyKeys("userId");

        // Webhook da assinatura criada: fica pendente de associação.
        String subId = "sub_" + UUID.randomUUID();
        Instant t0 = Instant.now().minusSeconds(120);
        assertThat(sync.apply("evt_a_" + subId, "customer.subscription.created", t0,
                new SubscriptionSnapshot(subId, "cus_" + owner.getId(), "active", null, false, null,
                        owner.getId().toString())))
                .isEqualTo(Outcome.APPLIED);
        // Repetido: processado uma vez.
        assertThat(sync.apply("evt_a_" + subId, "customer.subscription.created", t0,
                new SubscriptionSnapshot(subId, "cus_" + owner.getId(), "active", null, false, null,
                        owner.getId().toString())))
                .isEqualTo(Outcome.DUPLICATE);

        assertThat(meService.getMe(owner.getEmail()).pendingSubscription().access())
                .isEqualTo(SubscriptionAccess.OPERATIONAL);

        // A assinatura pendente autoriza criar o primeiro estabelecimento e é associada a ele.
        Establishment request = new Establishment();
        request.setName("Primeiro Bar");
        Establishment created = establishmentService.create(request, owner.getEmail());

        assertThat(created).isNotNull();
        EstablishmentSubscription attached = subscriptions.findByEstablishment_Id(created.getId()).orElseThrow();
        assertThat(attached.getStripeSubscriptionId()).isEqualTo(subId);
        var me = meService.getMe(owner.getEmail());
        assertThat(me.pendingSubscription()).isNull();
        assertThat(me.establishments().getFirst().subscription().access()).isEqualTo(SubscriptionAccess.OPERATIONAL);

        // Eventos seguintes atualizam a assinatura já associada; um antigo é ignorado.
        sync.apply("evt_b_" + subId, "customer.subscription.updated", t0.plusSeconds(60),
                new SubscriptionSnapshot(subId, "cus_" + owner.getId(), "past_due", null, false, null, null));
        assertThat(sync.apply("evt_old_" + subId, "customer.subscription.updated", t0.minusSeconds(60),
                new SubscriptionSnapshot(subId, "cus_" + owner.getId(), "active", null, false, null, null)))
                .isEqualTo(Outcome.IGNORED_OUT_OF_ORDER);
        assertThat(meService.getMe(owner.getEmail()).establishments().getFirst().subscription().access())
                .isEqualTo(SubscriptionAccess.GRACE);
    }

    @Test
    void eventWithoutEstablishmentIsAssociatedOnlyWhenTheOwnerHasExactlyOne() {
        Shop single = shop("none");
        String subSingle = "sub_" + UUID.randomUUID();
        assertThat(sync.apply("evt_" + subSingle, "customer.subscription.updated", Instant.now(),
                new SubscriptionSnapshot(subSingle, "cus", "active", null, false, null, single.owner.getId().toString())))
                .isEqualTo(Outcome.APPLIED);
        assertThat(subscriptions.findByEstablishment_Id(single.establishment.getId())).isPresent();

        Shop multi = shop("none");
        establishment(multi.owner, "Outro");
        String subMulti = "sub_" + UUID.randomUUID();
        assertThat(sync.apply("evt_" + subMulti, "customer.subscription.updated", Instant.now(),
                new SubscriptionSnapshot(subMulti, "cus", "active", null, false, null, multi.owner.getId().toString())))
                .isEqualTo(Outcome.AMBIGUOUS);
        assertThat(subscriptions.findAll()).noneMatch(s -> s.getStripeSubscriptionId().equals(subMulti));
    }

    // ---------- helpers ----------

    private Map<String, String> capturedMetadata() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> captor = ArgumentCaptor.forClass(Map.class);
        verify(checkoutGateway, org.mockito.Mockito.atLeastOnce())
                .createSubscriptionCheckout(anyString(), anyString(), captor.capture());
        return captor.getValue();
    }

    private static void assertSubscriptionInactive(Runnable call) {
        assertApiCode(call, AccessService.CODE_SUBSCRIPTION_INACTIVE);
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

    /** Estabelecimento com OWNER, WAITER, 2 mesas, 2 cartões e 1 produto. */
    private Shop shop(String subscriptionState) {
        Shop s = new Shop();
        s.owner = user("owner");
        s.ownerEmail = s.owner.getEmail();
        UserModel waiter = user("waiter");
        s.waiterEmail = waiter.getEmail();
        s.establishment = establishment(s.owner, "Bar");
        link(waiter, s.establishment, UserRoleEnum.WAITER);

        s.table1 = table(s.establishment, 1);
        s.table2 = table(s.establishment, 2);
        s.card1 = card(s.establishment);
        s.card2 = card(s.establishment);

        ProductModel product = new ProductModel();
        product.setName("Cerveja");
        product.setPrice(new BigDecimal("12.50"));
        product.setEstablishment(s.establishment);
        s.product = productRepository.save(product);

        switch (subscriptionState) {
            case "active" -> s.subscription("active", null);
            case "grace" -> s.subscription("past_due", Instant.now().minus(Duration.ofDays(2)));
            case "restricted" -> s.subscription("past_due", Instant.now().minus(Duration.ofDays(8)));
            default -> { /* sem assinatura */ }
        }
        return s;
    }

    private TableModel table(Establishment e, int number) {
        TableModel t = new TableModel();
        t.setNumber(number);
        t.setStatus(TableStatusEnum.OPEN);
        t.setEstablishment(e);
        return tableRepository.save(t);
    }

    private CardModel card(Establishment e) {
        CardModel c = new CardModel();
        c.setCardCode("NFC-" + UUID.randomUUID());
        c.setEstablishment(e);
        return cardRepository.save(c);
    }

    class Shop {
        UserModel owner;
        String ownerEmail;
        String waiterEmail;
        Establishment establishment;
        TableModel table1;
        TableModel table2;
        CardModel card1;
        CardModel card2;
        ProductModel product;
        EstablishmentSubscription subscription;

        void subscription(String status, Instant pastDueSince) {
            EstablishmentSubscription row = new EstablishmentSubscription();
            row.setEstablishment(establishment);
            row.setOwnerUser(owner);
            row.setStripeSubscriptionId("sub_" + UUID.randomUUID());
            row.setStripeStatus(status);
            row.setPastDueSince(pastDueSince);
            row.setStatusEventAt(pastDueSince != null ? pastDueSince : Instant.now());
            row.setUpdatedAt(Instant.now());
            subscription = subscriptions.save(row);
        }

        void restrict() {
            pastDueSince(Instant.now().minus(Duration.ofDays(8)));
        }

        void pastDueSince(Instant since) {
            subscription.setStripeStatus("past_due");
            subscription.setPastDueSince(since);
            subscription.setStatusEventAt(since);
            subscription = subscriptions.save(subscription);
        }

        ProductRequest productRequest() {
            return new ProductRequest("Novo produto", new BigDecimal("9.90"), establishment.getId(), null, null);
        }

        OrderModel addItems(String email, CardModel card, TableModel table) {
            return orderService.addItemsToOrder(card.getCardCode(), table.getId(),
                    List.of(new PedidoDTO(product.getId(), 1, null)), email, null);
        }
    }
}
