package com.lucasmaciel404.pdv_api.database;

import com.lucasmaciel404.pdv_api.dto.PedidoDTO;
import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentMethodEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.RefundStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TableStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TapPaymentMethodEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.request.CashPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.request.RefundRequest;
import com.lucasmaciel404.pdv_api.dto.request.TapDeviceReportRequest;
import com.lucasmaciel404.pdv_api.dto.request.TapStartRequest;
import com.lucasmaciel404.pdv_api.dto.response.OrderFinancialSummaryResponse;
import com.lucasmaciel404.pdv_api.dto.response.OrderHistoryItemResponse;
import com.lucasmaciel404.pdv_api.dto.response.RefundResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.CardModel;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.EstablishmentInfinitePayConfig;
import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.OrderPaymentModel;
import com.lucasmaciel404.pdv_api.model.ProductModel;
import com.lucasmaciel404.pdv_api.model.TableModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.CardRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentInfinitePayConfigRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRefundRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.repository.ProductRepository;
import com.lucasmaciel404.pdv_api.repository.TableRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.service.OrderHistoryService;
import com.lucasmaciel404.pdv_api.service.OrderService;
import com.lucasmaciel404.pdv_api.service.crypto.DocumentCipher;
import com.lucasmaciel404.pdv_api.service.payment.OrderPaymentService;
import com.lucasmaciel404.pdv_api.service.payment.OrderRefundService;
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
 * Estornos em PostgreSQL 16.15 descartável (migrations até a V13, Hibernate
 * em validate): dinheiro e Tap, total e parcial, reservas, limite do valor
 * pago, comanda que continua fechada, pagamento original intacto, resumo e
 * histórico, idempotência e corridas.
 *
 * Comanda padrão: 2 × R$ 12,50 = R$ 25,00 + 10% = R$ 27,50.
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "jwt.secret=test-secret-with-at-least-256-bits-0123456789abcdef",
        "jwt.expiration=3600000",
        "stripe.secret-key=sk_test_dummy",
        "stripe.webhook-secret=whsec_dummy",
        "resend.api.key=re_dummy",
        "documents.encryption.keys=v1:MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "documents.encryption.active-key=v1"
})
@Testcontainers(disabledWithoutDocker = true)
class OrderRefundIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private OrderRefundService refunds;
    @Autowired private OrderService orderService;
    @Autowired private OrderPaymentService payments;
    @Autowired private OrderHistoryService history;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderPaymentRepository paymentRepository;
    @Autowired private OrderPaymentRefundRepository refundRepository;
    @Autowired private EstablishmentRepository establishmentRepository;
    @Autowired private EstablishmentSubscriptionRepository subscriptionRepository;
    @Autowired private EstablishmentInfinitePayConfigRepository infinitePayConfigs;
    @Autowired private UserRepository userRepository;
    @Autowired private UserEstablishmentRepository linkRepository;
    @Autowired private TableRepository tableRepository;
    @Autowired private CardRepository cardRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private DocumentCipher cipher;
    @Autowired private JdbcTemplate jdbc;

    // ---------------------------------------------------------------------
    // Dinheiro
    // ---------------------------------------------------------------------

    @Test
    void fullCashRefundIsPendingUntilConfirmedAndNeverReopensTheOrder() {
        Shop s = shop();
        Sale sale = s.cashSale();

        RefundResponse pending = refunds.request(sale.order, sale.payment, refund(null, "Cliente reclamou"),
                s.owner, null).refund();
        assertThat(pending.status()).isEqualTo(RefundStatusEnum.PENDING);
        assertThat(pending.moneyReturned()).isFalse();
        assertThat(pending.requiresExternalConfirmation()).isTrue();
        assertThat(pending.settlementMode()).isEqualTo(OrderRefundService.SETTLEMENT_CASH);
        assertMoney(pending.amount(), "27.50");

        // Pendente não é dinheiro devolvido: só reserva o valor.
        OrderFinancialSummaryResponse requested = payments.summary(sale.order, s.owner, null);
        assertMoney(requested.paidAmount(), "27.50");
        assertMoney(requested.refundedAmount(), "0.00");
        assertMoney(requested.pendingRefundAmount(), "27.50");
        assertMoney(requested.netPaidAmount(), "27.50");
        assertMoney(requested.refundableAmount(), "0.00");
        assertMoney(requested.pendingAmount(), "0.00");

        RefundResponse confirmed = refunds.confirm(sale.order, pending.id(), null, s.owner, null);
        assertThat(confirmed.status()).isEqualTo(RefundStatusEnum.CONFIRMED);
        assertThat(confirmed.moneyReturned()).isTrue();
        assertThat(confirmed.confirmedByUserId()).isEqualTo(userId(s.owner));
        assertThat(confirmed.requestedByUserId()).isEqualTo(userId(s.owner));

        OrderFinancialSummaryResponse after = payments.summary(sale.order, s.owner, null);
        assertMoney(after.paidAmount(), "27.50");
        assertMoney(after.refundedAmount(), "27.50");
        assertMoney(after.netPaidAmount(), "0.00");
        assertMoney(after.refundableAmount(), "0.00");
        assertMoney(after.pendingRefundAmount(), "0.00");
        assertThat(after.payments()).singleElement().satisfies(p -> {
            assertMoney(p.amount(), "27.50");
            assertMoney(p.refundedAmount(), "27.50");
            assertMoney(p.refundableAmount(), "0.00");
        });

        // Comanda continua fechada, com os valores originais; pagamento intacto.
        OrderModel order = orderRepository.findById(sale.order).orElseThrow();
        assertThat(order.getStatus()).isEqualTo(OrderStatusEnum.CLOSED);
        assertMoney(order.getTotalAmount(), "27.50");
        assertThat(after.balanceDue()).isEqualByComparingTo("0.00");
        OrderPaymentModel payment = paymentRepository.findById(sale.payment).orElseThrow();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatusEnum.CONFIRMED);
        assertMoney(payment.getAmount(), "27.50");
        assertMoney(payment.getReceivedAmount(), "30.00");
        assertMoney(payment.getChangeAmount(), "2.50");

        assertApiCode(() -> refunds.request(sale.order, sale.payment, refund("1.00", "x"), s.owner, null),
                OrderRefundService.CODE_NOTHING_TO_REFUND);

        // Histórico distingue recebido e devolvido.
        OrderHistoryItemResponse row = history.history(s.owner, null, null, null, null, 0, 20).content().getFirst();
        assertMoney(row.paidAmount(), "27.50");
        assertMoney(row.refundedAmount(), "27.50");
        assertMoney(row.netPaidAmount(), "0.00");
        assertThat(row.status()).isEqualTo(OrderStatusEnum.CLOSED);
    }

    @Test
    void severalPartialCashRefundsNeverExceedWhatWasPaid() {
        Shop s = shop();
        Sale sale = s.cashSale();

        confirmed(s, sale, "10.00");

        // Uma solicitação pendente por vez.
        RefundResponse second = refunds.request(sale.order, sale.payment, refund("7.50", "x"), s.owner, null).refund();
        assertApiCode(() -> refunds.request(sale.order, sale.payment, refund("1.00", "x"), s.owner, null),
                OrderRefundService.CODE_REFUND_PENDING_EXISTS);
        refunds.confirm(sale.order, second.id(), null, s.owner, null);

        // Restam 10,00: 10,01 passa do limite; falha libera a reserva.
        assertApiCode(() -> refunds.request(sale.order, sale.payment, refund("10.01", "x"), s.owner, null),
                OrderRefundService.CODE_REFUND_EXCEEDS_AVAILABLE);
        RefundResponse failed = refunds.request(sale.order, sale.payment, refund("4.00", "x"), s.owner, null).refund();
        refunds.fail(sale.order, failed.id(), "Cliente não voltou", s.owner, null);
        RefundResponse canceled = refunds.request(sale.order, sale.payment, refund("4.00", "x"), s.owner, null).refund();
        refunds.cancel(sale.order, canceled.id(), null, s.owner, null);
        assertMoney(payments.summary(sale.order, s.owner, null).refundableAmount(), "10.00");

        confirmed(s, sale, "10.00");

        OrderFinancialSummaryResponse summary = payments.summary(sale.order, s.owner, null);
        assertMoney(summary.refundedAmount(), "27.50");
        assertMoney(summary.netPaidAmount(), "0.00");
        assertThat(refunds.listByPayment(sale.order, sale.payment, s.owner, null))
                .extracting(RefundResponse::status)
                .containsExactly(RefundStatusEnum.CONFIRMED, RefundStatusEnum.CONFIRMED, RefundStatusEnum.FAILED,
                        RefundStatusEnum.CANCELED, RefundStatusEnum.CONFIRMED);

        Integer overRefunded = jdbc.queryForObject("SELECT count(*) FROM order_payments p WHERE p.id = ? AND"
                + " (SELECT coalesce(sum(r.amount), 0) FROM order_payment_refunds r"
                + " WHERE r.payment_id = p.id AND r.status = 'CONFIRMED') > p.amount", Integer.class, sale.payment);
        assertThat(overRefunded).isZero();
    }

    // ---------------------------------------------------------------------
    // InfinitePay Tap (fluxo manual)
    // ---------------------------------------------------------------------

    @Test
    void tapRefundMustBeDoneInTheInfinitePayAppAndConfirmedByTheOwner() {
        Shop s = shop();
        Sale sale = s.tapSale();

        RefundResponse pending = refunds.request(sale.order, sale.payment, refund("10.00", "Devolução parcial"),
                s.owner, null).refund();
        assertThat(pending.paymentMethod()).isEqualTo(PaymentMethodEnum.INFINITEPAY_TAP);
        assertThat(pending.settlementMode()).isEqualTo(OrderRefundService.SETTLEMENT_INFINITEPAY);
        assertThat(pending.requiresExternalConfirmation()).isTrue();
        assertThat(pending.moneyReturned()).isFalse();
        assertMoney(payments.summary(sale.order, s.owner, null).refundedAmount(), "0.00");

        RefundResponse confirmed = refunds.confirm(sale.order, pending.id(), "EST-998877", s.owner, null);
        assertThat(confirmed.providerReference()).isEqualTo("EST-998877");
        assertMoney(payments.summary(sale.order, s.owner, null).refundedAmount(), "10.00");
        assertMoney(payments.summary(sale.order, s.owner, null).refundableAmount(), "17.50");

        // O pagamento Tap original não muda (NSU, status e valor).
        OrderPaymentModel payment = paymentRepository.findById(sale.payment).orElseThrow();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatusEnum.CONFIRMED);
        assertThat(payment.getTransactionNsu()).isEqualTo("NSU-1");
        assertMoney(payment.getAmount(), "27.50");
    }

    // ---------------------------------------------------------------------
    // O que não pode ser estornado
    // ---------------------------------------------------------------------

    @Test
    void onlyConfirmedPaymentsOfClosedOrdersCanBeRefunded() {
        Shop s = shop();

        // Comanda aberta, com dinheiro confirmado: não estorna.
        OrderModel open = s.open();
        payments.registerCash(open.getId(), cash("10.00", "10.00"), s.waiter, null);
        UUID openPayment = paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(open.getId()).getFirst().getId();
        assertApiCode(() -> refunds.request(open.getId(), openPayment, refund(null, "x"), s.owner, null),
                OrderRefundService.CODE_REFUND_ORDER_NOT_CLOSED);

        // Comanda fechada com tentativas recusada e cancelada antes do dinheiro.
        Shop t = shop();
        OrderModel order = t.open();
        UUID rejected = payments.startTap(order.getId(), debit("10.00"), t.owner, null).paymentId();
        payments.reportDevice(order.getId(), rejected, report(rejected, "NSU-R"), t.owner, null);
        payments.reject(order.getId(), rejected, "Não consta", t.owner, null);
        UUID canceled = payments.startTap(order.getId(), debit("10.00"), t.owner, null).paymentId();
        payments.cancel(order.getId(), canceled, null, t.owner, null);
        payments.registerCash(order.getId(), cash(null, "27.50"), t.waiter, null);
        orderService.closeByOrderId(order.getId(), t.waiter, null);

        for (UUID notConfirmed : List.of(rejected, canceled)) {
            assertApiCode(() -> refunds.request(order.getId(), notConfirmed, refund(null, "x"), t.owner, null),
                    OrderRefundService.CODE_REFUND_PAYMENT_NOT_CONFIRMED);
        }
        assertThatThrownBy(() -> refunds.request(order.getId(), UUID.randomUUID(), refund(null, "x"), t.owner, null))
                .isInstanceOf(EntityNotFoundException.class);
        assertThat(refundRepository.findAllByOrder_IdOrderByRequestedAtAsc(order.getId())).isEmpty();
    }

    @Test
    void waitersAndOtherEstablishmentsCannotTouchRefunds() {
        Shop s = shop();
        Shop other = shop();
        Sale sale = s.cashSale();
        RefundResponse pending = refunds.request(sale.order, sale.payment, refund("5.00", "x"), s.owner, null).refund();

        assertThatThrownBy(() -> refunds.request(sale.order, sale.payment, refund("1.00", "x"), s.waiter, null))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> refunds.confirm(sale.order, pending.id(), null, s.waiter, null))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> refunds.listByOrder(sale.order, s.waiter, null))
                .isInstanceOf(ResponseStatusException.class);

        assertThatThrownBy(() -> refunds.confirm(sale.order, pending.id(), null, other.owner, null))
                .isInstanceOf(EntityNotFoundException.class);
        assertApiCode(() -> refunds.listByOrder(sale.order, other.owner, s.establishment.getId().toString()),
                "MEMBERSHIP_REQUIRED");

        assertThat(refundRepository.findById(pending.id()).orElseThrow().getStatus())
                .isEqualTo(RefundStatusEnum.PENDING);
        // WAITER continua vendo os totais no resumo.
        assertMoney(payments.summary(sale.order, s.waiter, null).pendingRefundAmount(), "5.00");
    }

    // ---------------------------------------------------------------------
    // Idempotência e banco
    // ---------------------------------------------------------------------

    @Test
    void repeatedRequestsAreIdempotentAndTheDatabaseKeepsOnePendingPerPayment() {
        Shop s = shop();
        Sale sale = s.cashSale();
        UUID key = UUID.randomUUID();

        OrderRefundService.Registration first = refunds.request(sale.order, sale.payment,
                new RefundRequest(new BigDecimal("5.00"), "x", key), s.owner, null);
        OrderRefundService.Registration again = refunds.request(sale.order, sale.payment,
                new RefundRequest(new BigDecimal("5.00"), "x", key), s.owner, null);
        assertThat(first.created()).isTrue();
        assertThat(again.created()).isFalse();
        assertThat(again.refund().id()).isEqualTo(first.refund().id());
        assertApiCode(() -> refunds.request(sale.order, sale.payment, new RefundRequest(new BigDecimal("6.00"), "x", key),
                s.owner, null), "IDEMPOTENCY_KEY_REUSED");

        // Confirmar duas vezes: mesmo resultado, um único registro.
        RefundResponse c1 = refunds.confirm(sale.order, first.refund().id(), null, s.owner, null);
        RefundResponse c2 = refunds.confirm(sale.order, first.refund().id(), "ignorado", s.owner, null);
        assertThat(c2.confirmedAt()).isEqualTo(c1.confirmedAt());
        assertThat(c2.providerReference()).isNull();

        // O índice único barra uma segunda pendência mesmo fora do serviço.
        refunds.request(sale.order, sale.payment, refund("1.00", "x"), s.owner, null);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO order_payment_refunds (id, establishment_id, order_id,"
                        + " payment_id, payment_method, amount, status, reason, requested_at, requested_by)"
                        + " VALUES (?, ?, ?, ?, 'CASH', 1.00, 'PENDING', 'x', now(), ?)",
                UUID.randomUUID(), s.establishment.getId(), sale.order, sale.payment, userId(s.owner)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---------------------------------------------------------------------
    // Concorrência
    // ---------------------------------------------------------------------

    @Test
    void simultaneousRequestsNeverReserveMoreThanWasPaid() throws Exception {
        for (int round = 0; round < 5; round++) {
            Shop s = shop();
            Sale sale = s.cashSale();

            List<Object> outcomes = race(
                    () -> refunds.request(sale.order, sale.payment, refund("20.00", "a"), s.owner, null),
                    () -> refunds.request(sale.order, sale.payment, refund("20.00", "b"), s.owner, null));

            assertThat(outcomes).filteredOn(o -> o instanceof OrderRefundService.Registration).hasSize(1);
            assertThat(outcomes).filteredOn(o -> o instanceof ApiException).hasSize(1);
            assertThat(refundRepository.findAllByPayment_IdOrderByRequestedAtAsc(sale.payment)).hasSize(1);
        }
    }

    @Test
    void confirmingAndCancelingTheSameRefundAtOnceEndsInExactlyOneState() throws Exception {
        for (int round = 0; round < 5; round++) {
            Shop s = shop();
            Sale sale = s.cashSale();
            UUID id = refunds.request(sale.order, sale.payment, refund("10.00", "x"), s.owner, null).refund().id();

            List<Object> outcomes = race(
                    () -> refunds.confirm(sale.order, id, null, s.owner, null),
                    () -> refunds.cancel(sale.order, id, "desisti", s.owner, null));

            assertThat(outcomes).filteredOn(o -> o instanceof RefundResponse).hasSize(1);
            assertThat(outcomes).filteredOn(o -> o instanceof ApiException a
                    && OrderRefundService.CODE_REFUND_NOT_PENDING.equals(a.getCode())).hasSize(1);
            RefundStatusEnum finalStatus = refundRepository.findById(id).orElseThrow().getStatus();
            assertThat(finalStatus).isIn(RefundStatusEnum.CONFIRMED, RefundStatusEnum.CANCELED);
            assertMoney(payments.summary(sale.order, s.owner, null).refundedAmount(),
                    finalStatus == RefundStatusEnum.CONFIRMED ? "10.00" : "0.00");
        }
    }

    // ---------------------------------------------------------------------
    // Auxiliares
    // ---------------------------------------------------------------------

    record Sale(UUID order, UUID payment) {
    }

    private void confirmed(Shop s, Sale sale, String amount) {
        RefundResponse r = refunds.request(sale.order, sale.payment, refund(amount, "parcial"), s.owner, null).refund();
        refunds.confirm(sale.order, r.id(), null, s.owner, null);
    }

    private static List<Object> race(Callable<Object> first, Callable<Object> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> call : List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return call.call();
                    } catch (RuntimeException e) {
                        return e;
                    }
                }));
            }
            start.countDown();
            List<Object> outcomes = new ArrayList<>();
            for (Future<Object> future : futures) {
                outcomes.add(future.get());
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    private static RefundRequest refund(String amount, String reason) {
        return new RefundRequest(amount != null ? new BigDecimal(amount) : null, reason, null);
    }

    private static CashPaymentRequest cash(String amount, String received) {
        return new CashPaymentRequest(amount != null ? new BigDecimal(amount) : null, new BigDecimal(received), null);
    }

    private static TapStartRequest debit(String amount) {
        return new TapStartRequest(new BigDecimal(amount), TapPaymentMethodEnum.DEBIT, null, null);
    }

    private static TapDeviceReportRequest report(UUID paymentId, String nsu) {
        return new TapDeviceReportRequest(paymentId.toString(), nsu, "AUT-1");
    }

    private static void assertApiCode(Runnable call, String code) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo(code));
    }

    private static void assertMoney(BigDecimal actual, String expected) {
        assertThat(actual).isEqualByComparingTo(expected);
    }

    private UUID userId(String email) {
        return userRepository.findByEmail(email).orElseThrow().getId();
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
        s.table1 = table(s.establishment);
        s.card1 = card(s.establishment, "NFC-1-" + suffix);
        s.beer = product(s.establishment);

        EstablishmentInfinitePayConfig config = new EstablishmentInfinitePayConfig();
        config.setEstablishment(s.establishment);
        config.setHandle("loja_" + suffix);
        config.setDocNumber(cipher.encrypt("27346981000144", s.establishment.getId()));
        config.setActive(true);
        config.setUpdatedBy(userRepository.findByEmail(s.owner).orElseThrow());
        config.setCreatedAt(Instant.now());
        config.setUpdatedAt(Instant.now());
        infinitePayConfigs.save(config);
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

    private TableModel table(Establishment e) {
        TableModel table = new TableModel();
        table.setNumber(1);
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

    private ProductModel product(Establishment e) {
        ProductModel product = new ProductModel();
        product.setName("Cerveja");
        product.setPrice(new BigDecimal("12.50"));
        product.setEstablishment(e);
        return productRepository.save(product);
    }

    class Shop {
        Establishment establishment;
        String owner;
        String waiter;
        TableModel table1;
        CardModel card1;
        ProductModel beer;

        OrderModel open() {
            return orderService.addItemsToOrder(card1.getCardCode(), table1.getId(),
                    List.of(new PedidoDTO(beer.getId(), 2, null)), waiter, null);
        }

        /** Comanda de R$ 27,50 paga em dinheiro (recebido 30,00, troco 2,50) e fechada. */
        Sale cashSale() {
            OrderModel order = open();
            payments.registerCash(order.getId(), cash(null, "30.00"), waiter, null);
            orderService.closeByOrderId(order.getId(), waiter, null);
            return new Sale(order.getId(),
                    paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(order.getId()).getFirst().getId());
        }

        /** Comanda de R$ 27,50 paga com Tap conciliado pelo OWNER e fechada. */
        Sale tapSale() {
            OrderModel order = open();
            UUID tap = payments.startTap(order.getId(), debit("27.50"), owner, null).paymentId();
            payments.reportDevice(order.getId(), tap, report(tap, "NSU-1"), owner, null);
            payments.confirm(order.getId(), tap, owner, null);
            orderService.closeByOrderId(order.getId(), owner, null);
            return new Sale(order.getId(), tap);
        }
    }
}
