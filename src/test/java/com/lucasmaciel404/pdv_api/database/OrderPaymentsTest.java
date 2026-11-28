package com.lucasmaciel404.pdv_api.database;

import com.lucasmaciel404.pdv_api.dto.PedidoDTO;
import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentMethodEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TableStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.request.CashPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.request.TapPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.response.OrderFinancialSummaryResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.CardModel;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;
import com.lucasmaciel404.pdv_api.model.OrderItemsModel;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.ProductModel;
import com.lucasmaciel404.pdv_api.model.TableModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.CardRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.repository.OrderItemsRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.repository.ProductRepository;
import com.lucasmaciel404.pdv_api.repository.TableRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.service.OrderService;
import com.lucasmaciel404.pdv_api.service.payment.OrderPaymentService;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T9: pagamentos de comanda em PostgreSQL 16.15 descartável com a V5.
 *
 * Comanda padrão: 2 × R$ 12,50 = R$ 25,00 + 10% de taxa = R$ 27,50.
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
class OrderPaymentsTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private OrderPaymentService payments;
    @Autowired private OrderService orderService;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderItemsRepository itemsRepository;
    @Autowired private OrderPaymentRepository paymentRepository;
    @Autowired private EstablishmentRepository establishmentRepository;
    @Autowired private EstablishmentSubscriptionRepository subscriptionRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserEstablishmentRepository linkRepository;
    @Autowired private TableRepository tableRepository;
    @Autowired private CardRepository cardRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private JdbcTemplate jdbc;

    // ---------- cálculo e fechamento ----------

    @Test
    void totalsAreComputedByTheServerAndCloseRequiresZeroBalance() {
        Shop s = shop();
        OrderModel order = s.open();

        OrderFinancialSummaryResponse summary = payments.summary(order.getId(), s.waiter, null);
        assertMoney(summary.subtotal(), "25.00");
        assertMoney(summary.serviceFeeAmount(), "2.50");
        assertMoney(summary.total(), "27.50");
        assertMoney(summary.balanceDue(), "27.50");
        assertThat(summary.canClose()).isFalse();

        assertApiCode(() -> orderService.closeByOrderId(order.getId(), s.owner, null),
                OrderPaymentService.CODE_BALANCE_DUE);
        assertThat(status(order)).isEqualTo(OrderStatusEnum.OPEN);
    }

    @Test
    void partialCashWithChangeAndTapConfirmedByOwnerSettlesAndCloses() {
        Shop s = shop();
        OrderModel order = s.open();

        // WAITER: parte em dinheiro, com troco calculado pelo servidor.
        var cash = payments.registerCash(order.getId(), cash("10.00", "20.00"), s.waiter, null).summary();
        assertMoney(cash.paidAmount(), "10.00");
        assertMoney(cash.payments().getFirst().changeAmount(), "10.00");
        assertThat(cash.payments().getFirst().status()).isEqualTo(PaymentStatusEnum.CONFIRMED);

        // OWNER: restante no Tap, pendente de conciliação.
        var tap = payments.reportTap(order.getId(), tap("17.50", null), s.owner, null).summary();
        assertMoney(tap.pendingAmount(), "17.50");
        assertMoney(tap.balanceDue(), "17.50");
        assertMoney(tap.availableToPay(), "0.00");
        assertThat(tap.canClose()).isFalse();

        // Pendente mantém a comanda (e a mesa) ocupada.
        assertApiCode(() -> orderService.closeByOrderId(order.getId(), s.owner, null),
                OrderPaymentService.CODE_BALANCE_DUE);
        assertThat(orderRepository.existsByCard_IdAndStatus(s.card1.getId(), OrderStatusEnum.OPEN)).isTrue();

        UUID tapId = paymentOf(order, PaymentMethodEnum.INFINITEPAY_TAP);
        var confirmed = payments.confirm(order.getId(), tapId, s.owner, null);
        assertMoney(confirmed.balanceDue(), "0.00");
        assertThat(confirmed.canClose()).isTrue();

        // WAITER fecha; valores congelados.
        orderService.closeByOrderId(order.getId(), s.waiter, null);
        OrderModel closed = orderRepository.findById(order.getId()).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(OrderStatusEnum.CLOSED);
        assertMoney(closed.getTotalAmount(), "27.50");
        assertMoney(closed.getServiceFeeAmount(), "2.50");

        assertApiCode(() -> payments.registerCash(order.getId(), cash(null, "5.00"), s.waiter, null),
                OrderPaymentService.CODE_ORDER_NOT_OPEN);
    }

    @Test
    void cashDefaultsToTheWholeBalanceAndRejectsInvalidAmounts() {
        Shop s = shop();
        OrderModel order = s.open();

        assertApiCode(() -> payments.registerCash(order.getId(), cash("27.51", "30.00"), s.waiter, null),
                OrderPaymentService.CODE_PAYMENT_EXCEEDS_BALANCE);
        assertApiCode(() -> payments.registerCash(order.getId(), cash("20.00", "19.99"), s.waiter, null),
                OrderPaymentService.CODE_CASH_RECEIVED_INSUFFICIENT);

        var paid = payments.registerCash(order.getId(), cash(null, "50.00"), s.waiter, null).summary();
        assertMoney(paid.payments().getFirst().amount(), "27.50");
        assertMoney(paid.payments().getFirst().changeAmount(), "22.50");
        assertThat(paid.canClose()).isTrue();

        assertApiCode(() -> payments.registerCash(order.getId(), cash(null, "10.00"), s.waiter, null),
                OrderPaymentService.CODE_NOTHING_TO_PAY);
    }

    // ---------- comandas fechadas antes da T9 ----------

    @Test
    void legacyClosedOrderWithoutPaymentsHasZeroBalanceAndIsFlagged() {
        Shop s = shop();
        // Como o fluxo anterior gravava: CLOSED, totais congelados, sem pagamentos
        // e sem o percentual marcado como congelado (default da V5).
        OrderModel legacy = new OrderModel();
        legacy.setEstablishment(s.establishment);
        legacy.setTable(s.table1);
        legacy.setCard(s.card1);
        legacy.setStatus(OrderStatusEnum.CLOSED);
        legacy.setSubtotalAmount(new BigDecimal("25.00"));
        legacy.setServiceFeePercentage(BigDecimal.TEN);
        legacy.setServiceFeeAmount(new BigDecimal("2.50"));
        legacy.setTotalAmount(new BigDecimal("27.50"));
        legacy.setClosedAt(java.time.LocalDateTime.now().minusDays(3));
        UUID id = orderRepository.save(legacy).getId();

        OrderFinancialSummaryResponse summary = payments.summary(id, s.waiter, null);
        assertThat(summary.legacyUntracked()).isTrue();
        assertMoney(summary.balanceDue(), "0.00");
        assertMoney(summary.paidAmount(), "0.00");
        assertMoney(summary.availableToPay(), "0.00");
        assertMoney(summary.total(), "27.50");
        assertThat(summary.payments()).isEmpty();
        assertThat(summary.canClose()).isFalse();

        // Nada é gravado: sem pagamentos fictícios e comanda inalterada.
        assertThat(paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(id)).isEmpty();
        OrderModel after = orderRepository.findById(id).orElseThrow();
        assertThat(after.isServiceFeePercentageFrozen()).isFalse();
        assertMoney(after.getTotalAmount(), "27.50");
        assertThat(after.getStatus()).isEqualTo(OrderStatusEnum.CLOSED);

        assertApiCode(() -> payments.registerCash(id, cash(null, "30.00"), s.owner, null),
                OrderPaymentService.CODE_ORDER_NOT_OPEN);
    }

    @Test
    void openAndT9ClosedOrdersKeepRealBalances() {
        Shop s = shop();

        // Aberta: saldo real, nunca marcada como antiga.
        OrderModel open = s.open();
        var openSummary = payments.summary(open.getId(), s.waiter, null);
        assertThat(openSummary.legacyUntracked()).isFalse();
        assertMoney(openSummary.balanceDue(), "27.50");

        // Fechada na T9 com pagamento.
        payments.registerCash(open.getId(), cash(null, "30.00"), s.waiter, null);
        orderService.closeByOrderId(open.getId(), s.waiter, null);
        var closed = payments.summary(open.getId(), s.waiter, null);
        assertThat(closed.legacyUntracked()).isFalse();
        assertMoney(closed.paidAmount(), "27.50");
        assertMoney(closed.balanceDue(), "0.00");
        assertThat(closed.payments()).hasSize(1);

        // Fechada na T9 com total zero (sem itens e sem pagamentos): não é antiga.
        UUID empty = orderService
                .createOrderByCardId(s.card2.getCardCode(), s.table2.getId(), s.waiter, null).id();
        orderService.closeByOrderId(empty, s.waiter, null);
        var emptyClosed = payments.summary(empty, s.waiter, null);
        assertThat(emptyClosed.legacyUntracked()).isFalse();
        assertMoney(emptyClosed.total(), "0.00");
        assertMoney(emptyClosed.balanceDue(), "0.00");
    }

    // ---------- InfiniteTap e conciliação ----------

    @Test
    void tapIsOwnerOnlyCannotExceedBalanceAndCanBeRejected() {
        Shop s = shop();
        OrderModel order = s.open();

        assertThatThrownBy(() -> payments.reportTap(order.getId(), tap("10.00", null), s.waiter, null))
                .isInstanceOf(ResponseStatusException.class);
        assertApiCode(() -> payments.reportTap(order.getId(), tap("27.51", null), s.owner, null),
                OrderPaymentService.CODE_PAYMENT_EXCEEDS_BALANCE);

        payments.reportTap(order.getId(), new TapPaymentRequest(new BigDecimal("27.50"), "NSU-123", "AUT-9", null),
                s.owner, null);
        UUID tapId = paymentOf(order, PaymentMethodEnum.INFINITEPAY_TAP);

        // O valor pendente fica reservado.
        assertApiCode(() -> payments.registerCash(order.getId(), cash(null, "50.00"), s.waiter, null),
                OrderPaymentService.CODE_NOTHING_TO_PAY);

        // Só o OWNER concilia.
        assertThatThrownBy(() -> payments.confirm(order.getId(), tapId, s.waiter, null))
                .isInstanceOf(ResponseStatusException.class);

        var rejected = payments.reject(order.getId(), tapId, "Não consta no extrato", s.owner, null);
        assertMoney(rejected.pendingAmount(), "0.00");
        assertMoney(rejected.availableToPay(), "27.50");
        assertThat(rejected.payments().getFirst().status()).isEqualTo(PaymentStatusEnum.REJECTED);
        assertThat(rejected.payments().getFirst().transactionNsu()).isEqualTo("NSU-123");

        assertApiCode(() -> payments.confirm(order.getId(), tapId, s.owner, null),
                OrderPaymentService.CODE_PAYMENT_NOT_PENDING);
        assertApiCode(() -> orderService.closeByOrderId(order.getId(), s.owner, null),
                OrderPaymentService.CODE_BALANCE_DUE);
    }

    // ---------- taxa de serviço ----------

    @Test
    void onlyOwnerWaivesTheFeeAndNeverBelowWhatWasPaid() {
        Shop s = shop();
        OrderModel order = s.open();

        assertThatThrownBy(() -> payments.setServiceFeeWaiver(order.getId(), true, s.waiter, null))
                .isInstanceOf(ResponseStatusException.class);

        var waived = payments.setServiceFeeWaiver(order.getId(), true, s.owner, null);
        assertThat(waived.serviceFeeWaived()).isTrue();
        assertMoney(waived.total(), "25.00");
        assertMoney(payments.setServiceFeeWaiver(order.getId(), false, s.owner, null).total(), "27.50");

        payments.registerCash(order.getId(), cash("26.00", "26.00"), s.waiter, null);
        assertApiCode(() -> payments.setServiceFeeWaiver(order.getId(), true, s.owner, null),
                OrderPaymentService.CODE_PAYMENTS_EXCEED_TOTAL);
        assertThat(payments.summary(order.getId(), s.owner, null).serviceFeeWaived()).isFalse();
    }

    @Test
    void feePercentageIsFrozenAtTheFirstPayment() {
        Shop s = shop();
        OrderModel order = s.open();
        payments.registerCash(order.getId(), cash("5.00", "5.00"), s.waiter, null);

        s.establishment.setDefaultServiceFeePercentage(new BigDecimal("20"));
        establishmentRepository.save(s.establishment);

        assertMoney(payments.summary(order.getId(), s.owner, null).total(), "27.50");
    }

    @Test
    void zeroBalanceWithWaivedFeeAndNoServiceStillCloses() {
        Shop s = shop();
        OrderModel order = s.open();
        payments.setServiceFeeWaiver(order.getId(), true, s.owner, null);
        payments.registerCash(order.getId(), cash(null, "25.00"), s.waiter, null);

        orderService.closeByOrderId(order.getId(), s.waiter, null);

        OrderModel closed = orderRepository.findById(order.getId()).orElseThrow();
        assertMoney(closed.getTotalAmount(), "25.00");
        assertMoney(closed.getServiceFeeAmount(), "0.00");
        assertThat(closed.isServiceFeeWaived()).isTrue();
    }

    // ---------- remoção de itens ----------

    @Test
    void waiterRemovesItemsButNeverBelowWhatWasPaid() {
        Shop s = shop();
        OrderModel order = s.open();
        orderService.addItemsToOrder(s.card1.getCardCode(), s.table1.getId(),
                List.of(new PedidoDTO(s.snack.getId(), 1, null)), s.waiter, null);
        assertMoney(payments.summary(order.getId(), s.waiter, null).total(), "33.00");

        payments.registerCash(order.getId(), cash("30.00", "30.00"), s.waiter, null);
        UUID snackItem = itemOf(order, s.snack);
        assertApiCode(() -> orderService.deleteItemById(snackItem, s.waiter, null),
                OrderPaymentService.CODE_PAYMENTS_EXCEED_TOTAL);
        assertThat(itemsRepository.findById(snackItem)).isPresent();

        // Com pagamento menor, o WAITER remove normalmente.
        Shop other = shop();
        OrderModel second = other.open();
        orderService.addItemsToOrder(other.card1.getCardCode(), other.table1.getId(),
                List.of(new PedidoDTO(other.snack.getId(), 1, null)), other.waiter, null);
        payments.registerCash(second.getId(), cash("20.00", "20.00"), other.waiter, null);
        orderService.deleteItemById(itemOf(second, other.snack), other.waiter, null);
        assertMoney(payments.summary(second.getId(), other.waiter, null).total(), "27.50");
    }

    // ---------- repetição, isolamento e concorrência ----------

    @Test
    void repeatedClientRequestIdRegistersOnce() {
        Shop s = shop();
        OrderModel order = s.open();
        UUID requestId = UUID.randomUUID();
        CashPaymentRequest request = new CashPaymentRequest(new BigDecimal("10.00"), new BigDecimal("10.00"), requestId);

        assertThat(payments.registerCash(order.getId(), request, s.waiter, null).created()).isTrue();
        var replay = payments.registerCash(order.getId(), request, s.waiter, null);
        assertThat(replay.created()).isFalse();
        assertThat(replay.summary().payments()).hasSize(1);
        assertMoney(replay.summary().paidAmount(), "10.00");

        OrderModel other = s.openSecond();
        assertApiCode(() -> payments.registerCash(other.getId(), request, s.waiter, null),
                OrderPaymentService.CODE_IDEMPOTENCY_KEY_REUSED);
    }

    @Test
    void anotherEstablishmentCannotSeeOrPayTheOrder() {
        Shop a = shop();
        Shop b = shop();
        OrderModel order = a.open();
        payments.reportTap(order.getId(), tap("5.00", null), a.owner, null);
        UUID tapId = paymentOf(order, PaymentMethodEnum.INFINITEPAY_TAP);

        assertThatThrownBy(() -> payments.summary(order.getId(), b.owner, null))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> payments.registerCash(order.getId(), cash(null, "50.00"), b.waiter, null))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> payments.confirm(order.getId(), tapId, b.owner, null))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void concurrentFullPaymentsSettleOnlyOnce() throws Exception {
        Shop s = shop();
        OrderModel order = s.open();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                Callable<Boolean> pay = () -> {
                    start.await();
                    try {
                        payments.registerCash(order.getId(), cash(null, "30.00"), s.waiter, null);
                        return true;
                    } catch (ApiException e) {
                        return false;
                    }
                };
                results.add(pool.submit(pay));
            }
            start.countDown();
            int succeeded = 0;
            for (Future<Boolean> result : results) {
                succeeded += result.get() ? 1 : 0;
            }
            assertThat(succeeded).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        assertMoney(payments.summary(order.getId(), s.owner, null).paidAmount(), "27.50");
    }

    @Test
    void concurrentTapReservationsCannotReserveTheSameBalanceAndWaiterCannotReconcile() throws Exception {
        Shop s = shop();
        OrderModel order = s.open();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        payments.reportTap(order.getId(), tap("27.50", null), s.owner, null);
                        return true;
                    } catch (ApiException e) {
                        return false;
                    }
                }));
            }
            start.countDown();
            int reserved = 0;
            for (Future<Boolean> result : results) {
                reserved += result.get() ? 1 : 0;
            }
            assertThat(reserved).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }

        var summary = payments.summary(order.getId(), s.owner, null);
        assertMoney(summary.pendingAmount(), "27.50");
        assertMoney(summary.paidAmount(), "0.00");
        UUID tapId = paymentOf(order, PaymentMethodEnum.INFINITEPAY_TAP);

        // WAITER não recusa nem confirma Tap, mesmo chamando o serviço diretamente.
        assertThatThrownBy(() -> payments.reject(order.getId(), tapId, "x", s.waiter, null))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(paymentRepository.findById(tapId).orElseThrow().getStatus())
                .isEqualTo(PaymentStatusEnum.DEVICE_REPORTED);
    }

    @Test
    void databaseRejectsPaymentsOfAnotherEstablishmentAndInconsistentCash() {
        Shop a = shop();
        Shop b = shop();
        OrderModel order = a.open();
        UUID creator = userRepository.findByEmail(a.owner).orElseThrow().getId();

        assertThatThrownBy(() -> insertPayment(order.getId(), b.establishment.getId(), creator,
                "CASH", "MANUAL", "CONFIRMED", "10.00", "10.00", "0.00"))
                .isInstanceOf(DataIntegrityViolationException.class);
        // Troco inconsistente: recebido ≠ valor + troco.
        assertThatThrownBy(() -> insertPayment(order.getId(), a.establishment.getId(), creator,
                "CASH", "MANUAL", "CONFIRMED", "10.00", "20.00", "5.00"))
                .isInstanceOf(DataIntegrityViolationException.class);
        // Dinheiro nunca fica pendente.
        assertThatThrownBy(() -> insertPayment(order.getId(), a.establishment.getId(), creator,
                "CASH", "MANUAL", "DEVICE_REPORTED", "10.00", "10.00", "0.00"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---------- helpers ----------

    private void insertPayment(UUID orderId, UUID establishmentId, UUID createdBy, String method, String provider,
                               String status, String amount, String received, String change) {
        jdbc.update("""
                insert into order_payments (id, order_id, establishment_id, method, provider, status, amount,
                    received_amount, change_amount, created_by, created_at, confirmed_by, confirmed_at)
                values (?, ?, ?, ?, ?, ?, ?::numeric, ?::numeric, ?::numeric, ?, now(), ?, now())
                """, UUID.randomUUID(), orderId, establishmentId, method, provider, status, amount, received, change,
                createdBy, createdBy);
    }

    private static CashPaymentRequest cash(String amount, String received) {
        return new CashPaymentRequest(amount != null ? new BigDecimal(amount) : null, new BigDecimal(received), null);
    }

    private static TapPaymentRequest tap(String amount, UUID requestId) {
        return new TapPaymentRequest(new BigDecimal(amount), null, null, requestId);
    }

    private UUID paymentOf(OrderModel order, PaymentMethodEnum method) {
        return paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(order.getId()).stream()
                .filter(p -> p.getMethod() == method).findFirst().orElseThrow().getId();
    }

    private UUID itemOf(OrderModel order, ProductModel product) {
        return itemsRepository.findAllByOrder_Id(order.getId()).stream()
                .filter(i -> i.getProduct().getId().equals(product.getId()))
                .map(OrderItemsModel::getId).findFirst().orElseThrow();
    }

    private OrderStatusEnum status(OrderModel order) {
        return orderRepository.findById(order.getId()).orElseThrow().getStatus();
    }

    private static void assertMoney(BigDecimal actual, String expected) {
        assertThat(actual).isEqualByComparingTo(expected);
    }

    private static void assertApiCode(Runnable call, String code) {
        assertThatThrownBy(call::run)
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getCode()).isEqualTo(code));
    }

    private Shop shop() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Shop s = new Shop();

        Establishment e = new Establishment();
        e.setName("Bar " + suffix);
        e.setDefaultServiceFeePercentage(BigDecimal.TEN);
        s.establishment = establishmentRepository.save(e);

        EstablishmentSubscription subscription = new EstablishmentSubscription();
        subscription.setEstablishment(s.establishment);
        subscription.setStripeSubscriptionId("sub_" + suffix);
        subscription.setStripeStatus("active");
        subscription.setStatusEventAt(Instant.now());
        subscription.setUpdatedAt(Instant.now());
        subscriptionRepository.save(subscription);

        s.owner = member(s.establishment, "owner-" + suffix, UserRoleEnum.OWNER);
        s.waiter = member(s.establishment, "waiter-" + suffix, UserRoleEnum.WAITER);
        s.table1 = table(s.establishment, 1);
        s.table2 = table(s.establishment, 2);
        s.card1 = card(s.establishment, "NFC-1-" + suffix);
        s.card2 = card(s.establishment, "NFC-2-" + suffix);
        s.beer = product(s.establishment, "Cerveja", "12.50");
        s.snack = product(s.establishment, "Porção", "5.00");
        return s;
    }

    private String member(Establishment e, String name, UserRoleEnum role) {
        UserModel user = new UserModel();
        user.setName(name);
        user.setEmail(name + "@test.com");
        user.setPassword("not-used");
        user.setRole(UserRoleEnum.USER);
        user = userRepository.save(user);

        UserEstablishment link = new UserEstablishment();
        link.setUser(user);
        link.setEstablishment(e);
        link.setRole(role);
        linkRepository.save(link);
        return user.getEmail();
    }

    private TableModel table(Establishment e, int number) {
        TableModel table = new TableModel();
        table.setNumber(number);
        table.setStatus(TableStatusEnum.OPEN);
        table.setEstablishment(e);
        return tableRepository.save(table);
    }

    private CardModel card(Establishment e, String code) {
        CardModel card = new CardModel();
        card.setCardCode(code);
        card.setEstablishment(e);
        return cardRepository.save(card);
    }

    private ProductModel product(Establishment e, String name, String price) {
        ProductModel product = new ProductModel();
        product.setName(name);
        product.setPrice(new BigDecimal(price));
        product.setEstablishment(e);
        return productRepository.save(product);
    }

    class Shop {
        Establishment establishment;
        String owner;
        String waiter;
        TableModel table1;
        TableModel table2;
        CardModel card1;
        CardModel card2;
        ProductModel beer;
        ProductModel snack;

        /** Comanda do cartão 1 na mesa 1 com 2 cervejas (R$ 27,50 com taxa). */
        OrderModel open() {
            return orderService.addItemsToOrder(card1.getCardCode(), table1.getId(),
                    List.of(new PedidoDTO(beer.getId(), 2, null)), waiter, null);
        }

        OrderModel openSecond() {
            return orderService.addItemsToOrder(card2.getCardCode(), table2.getId(),
                    List.of(new PedidoDTO(beer.getId(), 1, null)), waiter, null);
        }
    }
}
