package com.lucasmaciel404.pdv_api.database;

import com.lucasmaciel404.pdv_api.dto.PedidoDTO;
import com.lucasmaciel404.pdv_api.dto.enums.model.OrderAuditActionEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentMethodEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TableStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.request.CashPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.request.TapStartRequest;
import com.lucasmaciel404.pdv_api.dto.request.TapDeviceReportRequest;
import com.lucasmaciel404.pdv_api.dto.enums.model.TapDeviceIncidentKindEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TapPaymentMethodEnum;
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
import com.lucasmaciel404.pdv_api.service.infinitepay.InfinitePayConfigService;
import com.lucasmaciel404.pdv_api.dto.request.InfinitePayConfigRequest;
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
        "resend.api.key=re_dummy",
        // Chave só de teste (32 bytes em Base64).
        "documents.encryption.keys=v1:MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "documents.encryption.active-key=v1"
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
    @Autowired private com.lucasmaciel404.pdv_api.service.crypto.DocumentCipher cipher;
    @Autowired private com.lucasmaciel404.pdv_api.repository.EstablishmentInfinitePayConfigRepository infinitePayConfigs;
    @Autowired private com.lucasmaciel404.pdv_api.service.infinitepay.InfinitePayConfigService configService;
    @Autowired private com.lucasmaciel404.pdv_api.repository.OrderAuditEventRepository auditRepository;
    @Autowired private com.lucasmaciel404.pdv_api.repository.OrderPaymentDeviceIncidentRepository incidentRepository;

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
        var tap = reportedTap(order, "17.50", "NSU-1", null, s.owner);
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

        assertThatThrownBy(() -> payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.waiter, null))
                .isInstanceOf(ResponseStatusException.class);
        assertApiCode(() -> payments.startTap(order.getId(), debit(new BigDecimal("27.51"), null), s.owner, null),
                OrderPaymentService.CODE_PAYMENT_EXCEEDS_BALANCE);

        reportedTap(order, "27.50", "NSU-123", "AUT-9", s.owner);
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
        reportedTap(order, "5.00", "NSU-A", null, a.owner);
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
                        payments.startTap(order.getId(), debit(new BigDecimal("27.50"), null), s.owner, null);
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
                .isEqualTo(PaymentStatusEnum.PENDING);
    }

    // ---------- ciclo do InfiniteTap (V6) ----------

    @Test
    void tapLifecycleStartReportConfirmIsAuditedAndOnlyConfirmationSettles() {
        Shop s = shop();
        OrderModel order = s.open();

        var start = payments.startTap(order.getId(), debit(null, null), s.owner, null);
        assertThat(start.created()).isTrue();
        assertThat(start.status()).isEqualTo(PaymentStatusEnum.PENDING);
        assertMoney(start.amount(), "27.50");
        assertThat(start.amountInCents()).isEqualTo(2750L);
        assertThat(start.reference()).isEqualTo(start.paymentId().toString());
        assertMoney(start.summary().pendingAmount(), "27.50");
        assertMoney(start.summary().availableToPay(), "0.00");

        // Reserva impede cobrança duplicada.
        assertApiCode(() -> payments.registerCash(order.getId(), cash(null, "30.00"), s.waiter, null),
                OrderPaymentService.CODE_NOTHING_TO_PAY);
        assertApiCode(() -> payments.startTap(order.getId(), debit(new BigDecimal("1.00"), null), s.owner, null),
                OrderPaymentService.CODE_NOTHING_TO_PAY);

        var reported = payments.reportDevice(order.getId(), start.paymentId(), report(start.paymentId(), "NSU-1", "AUT-1"), s.owner, null);
        assertMoney(reported.paidAmount(), "0.00");
        assertThat(paymentRepository.findById(start.paymentId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatusEnum.DEVICE_REPORTED);
        assertApiCode(() -> orderService.closeByOrderId(order.getId(), s.owner, null),
                OrderPaymentService.CODE_BALANCE_DUE);
        assertApiCode(() -> payments.reportDevice(order.getId(), start.paymentId(), report(start.paymentId(), "NSU-2", null), s.owner, null),
                OrderPaymentService.CODE_TAP_DEVICE_REPORT_DIVERGENT);

        assertMoney(payments.confirm(order.getId(), start.paymentId(), s.owner, null).paidAmount(), "27.50");
        orderService.closeByOrderId(order.getId(), s.owner, null);

        assertThat(auditRepository.findAllByOrder_IdOrderByOccurredAtAsc(order.getId()))
                .extracting(e -> e.getAction())
                .containsExactly(OrderAuditActionEnum.TAP_STARTED, OrderAuditActionEnum.TAP_DEVICE_REPORTED,
                        OrderAuditActionEnum.TAP_DEVICE_REPORT_DIVERGENT, OrderAuditActionEnum.TAP_CONFIRMED);
    }

    @Test
    void rejectAndCancelAreDistinctAuditedAndReleaseTheReservation() {
        Shop s = shop();
        OrderModel order = s.open();

        UUID canceled = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.owner, null).paymentId();
        var afterCancel = payments.cancel(order.getId(), canceled, "Cliente desistiu", s.owner, null);
        assertMoney(afterCancel.availableToPay(), "27.50");

        UUID rejected = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.owner, null).paymentId();
        payments.reportDevice(order.getId(), rejected, report(rejected, "NSU-9", null), s.owner, null);
        var afterReject = payments.reject(order.getId(), rejected, "Não consta no extrato", s.owner, null);
        assertMoney(afterReject.availableToPay(), "27.50");
        assertMoney(afterReject.pendingAmount(), "0.00");

        assertThat(paymentRepository.findById(canceled).orElseThrow().getStatus()).isEqualTo(PaymentStatusEnum.CANCELED);
        assertThat(paymentRepository.findById(canceled).orElseThrow().getCancelReason()).isEqualTo("Cliente desistiu");
        assertThat(paymentRepository.findById(rejected).orElseThrow().getStatus()).isEqualTo(PaymentStatusEnum.REJECTED);

        assertApiCode(() -> payments.cancel(order.getId(), canceled, null, s.owner, null),
                OrderPaymentService.CODE_PAYMENT_NOT_PENDING);
        assertApiCode(() -> payments.confirm(order.getId(), rejected, s.owner, null),
                OrderPaymentService.CODE_PAYMENT_NOT_PENDING);

        assertThat(auditRepository.findAllByOrder_IdOrderByOccurredAtAsc(order.getId()))
                .extracting(e -> e.getAction())
                .contains(OrderAuditActionEnum.TAP_CANCELED, OrderAuditActionEnum.TAP_REJECTED);
    }

    @Test
    void waiterIsBlockedOnEveryTapStepAndSeesOnlyTheSummary() {
        Shop s = shop();
        OrderModel order = s.open();
        payments.registerCash(order.getId(), cash("5.00", "10.00"), s.waiter, null);
        var start = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.owner, null);
        payments.reportDevice(order.getId(), start.paymentId(), report(start.paymentId(), "NSU-SECRET", "AUT-SECRET"), s.owner, null);
        UUID id = start.paymentId();

        List<Runnable> tapCalls = List.of(
                () -> payments.startTap(order.getId(), debit(null, null), s.waiter, null),
                () -> payments.reportDevice(order.getId(), id, report(id, "x", null), s.waiter, null),
                () -> payments.confirm(order.getId(), id, s.waiter, null),
                () -> payments.reject(order.getId(), id, null, s.waiter, null),
                () -> payments.cancel(order.getId(), id, null, s.waiter, null),
                () -> payments.detail(order.getId(), id, s.waiter, null));
        for (Runnable call : tapCalls) {
            assertThatThrownBy(call::run).isInstanceOf(ResponseStatusException.class);
        }

        // WAITER: totais completos, só pagamentos em dinheiro, nenhum dado do Tap.
        var waiterView = payments.summary(order.getId(), s.waiter, null);
        assertMoney(waiterView.paidAmount(), "5.00");
        assertMoney(waiterView.pendingAmount(), "10.00");
        assertMoney(waiterView.availableToPay(), "12.50");
        assertThat(waiterView.payments()).extracting(p -> p.method()).containsOnly(PaymentMethodEnum.CASH);
        assertThat(waiterView.toString()).doesNotContain("NSU-SECRET").doesNotContain("AUT-SECRET");

        // OWNER: tudo, inclusive o detalhe individual.
        assertThat(payments.summary(order.getId(), s.owner, null).payments()).hasSize(2);
        assertThat(payments.detail(order.getId(), id, s.owner, null).transactionNsu()).isEqualTo("NSU-SECRET");
    }

    @Test
    void waiterCashResponsesNeverExposeTapDetailsEvenOnReplay() {
        Shop s = shop();
        OrderModel order = s.open();
        var start = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.owner, null);
        payments.reportDevice(order.getId(), start.paymentId(), report(start.paymentId(), "NSU-SECRET", "AUT-SECRET"), s.owner, null);
        CashPaymentRequest request = new CashPaymentRequest(new BigDecimal("5.00"), new BigDecimal("5.00"),
                UUID.randomUUID());

        var first = payments.registerCash(order.getId(), request, s.waiter, null);
        var replay = payments.registerCash(order.getId(), request, s.waiter, null);

        assertThat(replay.created()).isFalse();
        for (var summary : List.of(first.summary(), replay.summary())) {
            assertThat(summary.payments()).extracting(p -> p.method()).containsOnly(PaymentMethodEnum.CASH);
            assertThat(summary.toString()).doesNotContain("NSU-SECRET").doesNotContain("AUT-SECRET");
            assertMoney(summary.pendingAmount(), "10.00");
        }
    }

    @Test
    void repeatedAndConcurrentTapStartsReserveOnce() throws Exception {
        Shop s = shop();
        OrderModel order = s.open();
        UUID requestId = UUID.randomUUID();

        var first = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), requestId), s.owner, null);
        var replay = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), requestId), s.owner, null);
        assertThat(replay.created()).isFalse();
        assertThat(replay.paymentId()).isEqualTo(first.paymentId());
        assertMoney(replay.summary().pendingAmount(), "10.00");

        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    try {
                        payments.startTap(order.getId(), debit(null, null), s.owner, null);
                        return true;
                    } catch (ApiException e) {
                        return false;
                    }
                }));
            }
            go.countDown();
            int ok = 0;
            for (Future<Boolean> r : results) {
                ok += r.get() ? 1 : 0;
            }
            assertThat(ok).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        assertMoney(payments.summary(order.getId(), s.owner, null).pendingAmount(), "27.50");
    }

    // ---------- auditoria de itens e taxa (V6) ----------

    @Test
    void itemRemovalAndFeeWaiverAreAuditedWithSnapshot() {
        Shop s = shop();
        OrderModel order = s.open();
        orderService.addItemsToOrder(s.card1.getCardCode(), s.table1.getId(),
                List.of(new PedidoDTO(s.snack.getId(), 3, null)), s.waiter, null);
        UUID snackItem = itemOf(order, s.snack);

        orderService.deleteItemById(snackItem, "Pedido errado", s.waiter, null);
        payments.setServiceFeeWaiver(order.getId(), true, s.owner, null);
        payments.setServiceFeeWaiver(order.getId(), false, s.owner, null);

        var events = auditRepository.findAllByOrder_IdOrderByOccurredAtAsc(order.getId());
        assertThat(events).extracting(e -> e.getAction()).containsExactly(OrderAuditActionEnum.ITEM_REMOVED,
                OrderAuditActionEnum.SERVICE_FEE_WAIVED, OrderAuditActionEnum.SERVICE_FEE_RESTORED);

        var removal = events.getFirst();
        assertThat(removal.getOrderItemId()).isEqualTo(snackItem);
        assertThat(removal.getProductId()).isEqualTo(s.snack.getId());
        assertThat(removal.getProductName()).isEqualTo("Porção");
        assertThat(removal.getQuantity()).isEqualTo(3);
        assertMoney(removal.getUnitPrice(), "5.00");
        assertMoney(removal.getLineTotal(), "15.00");
        assertThat(removal.getReason()).isEqualTo("Pedido errado");
        assertThat(removal.getActor().getId())
                .isEqualTo(userRepository.findByEmail(s.waiter).orElseThrow().getId());
        assertThat(removal.getOccurredAt()).isNotNull();
        assertThat(itemsRepository.findById(snackItem)).isEmpty();

        // Remoção recusada (valores pagos) não deixa auditoria.
        payments.registerCash(order.getId(), cash("27.50", "27.50"), s.waiter, null);
        UUID beerItem = itemOf(order, s.beer);
        assertApiCode(() -> orderService.deleteItemById(beerItem, "x", s.waiter, null),
                OrderPaymentService.CODE_PAYMENTS_EXCEED_TOTAL);
        assertThat(auditRepository.findAllByOrder_IdOrderByOccurredAtAsc(order.getId())).hasSize(3);
    }

    // ---------- contrato InfiniteTap (V7) ----------

    @Test
    void tapBelowOneRealIsRejectedWithoutReservationOrAudit() {
        Shop s = shop();
        OrderModel order = s.open();

        assertApiCode(() -> payments.startTap(order.getId(), debit(new BigDecimal("0.99"), null), s.owner, null),
                OrderPaymentService.CODE_TAP_AMOUNT_BELOW_MINIMUM);
        assertApiCode(() -> payments.startTap(order.getId(), credit("1.50", 2), s.owner, null),
                OrderPaymentService.CODE_TAP_INSTALLMENTS_INVALID);

        assertThat(paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(order.getId())).isEmpty();
        assertThat(auditRepository.findAllByOrder_IdOrderByOccurredAtAsc(order.getId())).isEmpty();
        assertMoney(payments.summary(order.getId(), s.owner, null).availableToPay(), "27.50");

        // Dinheiro não tem esse mínimo.
        payments.registerCash(order.getId(), cash("0.50", "0.50"), s.waiter, null);
    }

    @Test
    void creditAndDebitRulesAreValidatedAndPersisted() {
        Shop s = shop();
        OrderModel order = s.open();

        var oneInstallment = payments.startTap(order.getId(), credit("5.00", 1), s.owner, null);
        assertThat(oneInstallment.paymentMethod()).isEqualTo("credit");
        assertThat(oneInstallment.installments()).isEqualTo(1);

        var twelve = payments.startTap(order.getId(), credit("12.00", 12), s.owner, null);
        assertThat(twelve.installments()).isEqualTo(12);
        assertThat(twelve.amountInCents()).isEqualTo(1200L);

        var debit = payments.startTap(order.getId(), debit(new BigDecimal("2.00"), null), s.owner, null);
        assertThat(debit.paymentMethod()).isEqualTo("debit");
        assertThat(debit.installments()).isNull();

        var stored = paymentRepository.findById(twelve.paymentId()).orElseThrow();
        assertThat(stored.getTapPaymentMethod()).isEqualTo(TapPaymentMethodEnum.CREDIT);
        assertThat(stored.getInstallments()).isEqualTo(12);
        assertThat(stored.getMethod()).isEqualTo(PaymentMethodEnum.INFINITEPAY_TAP);

        int before = paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(order.getId()).size();
        assertApiCode(() -> payments.startTap(order.getId(), credit("8.00", 13), s.owner, null),
                OrderPaymentService.CODE_TAP_INSTALLMENTS_INVALID);
        assertApiCode(() -> payments.startTap(order.getId(), credit("5.00", 6), s.owner, null),
                OrderPaymentService.CODE_TAP_INSTALLMENTS_INVALID);
        assertApiCode(() -> payments.startTap(order.getId(), credit("5.00", null), s.owner, null),
                OrderPaymentService.CODE_TAP_INSTALLMENTS_INVALID);
        assertApiCode(() -> payments.startTap(order.getId(), credit("5.00", 0), s.owner, null),
                OrderPaymentService.CODE_TAP_INSTALLMENTS_INVALID);
        assertApiCode(() -> payments.startTap(order.getId(),
                        new TapStartRequest(new BigDecimal("5.00"), TapPaymentMethodEnum.DEBIT, 1, null), s.owner, null),
                OrderPaymentService.CODE_TAP_INSTALLMENTS_INVALID);
        assertApiCode(() -> payments.startTap(order.getId(),
                        new TapStartRequest(new BigDecimal("5.00"), null, null, null), s.owner, null),
                OrderPaymentService.CODE_TAP_PAYMENT_METHOD_REQUIRED);
        assertThat(paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(order.getId())).hasSize(before);
    }

    @Test
    void deviceReportPersistsDocumentedMetadataAndWarningWithoutConfirming() {
        Shop s = shop();
        OrderModel order = s.open();
        var start = payments.startTap(order.getId(), credit("27.50", 3), s.owner, null);
        UUID id = start.paymentId();
        String nsu = UUID.randomUUID().toString();

        var reported = payments.reportDevice(order.getId(), id, new TapDeviceReportRequest(start.reference(), nsu,
                "A1B2C3", "mastercard", "user-77", "access-88", "merchant_dev_4", "27.346.981/0001-44",
                "installments is empty"), s.owner, null);

        assertMoney(reported.paidAmount(), "0.00");
        assertMoney(reported.pendingAmount(), "27.50");
        assertThat(reported.canClose()).isFalse();

        var detail = payments.detail(order.getId(), id, s.owner, null);
        assertThat(detail.status()).isEqualTo(PaymentStatusEnum.DEVICE_REPORTED);
        assertThat(detail.reportedOrderId()).isEqualTo(id.toString());
        assertThat(detail.transactionNsu()).isEqualTo(nsu);
        assertThat(detail.authorizationCode()).isEqualTo("A1B2C3");
        assertThat(detail.cardBrand()).isEqualTo("mastercard");
        assertThat(detail.deviceUserId()).isEqualTo("user-77");
        assertThat(detail.deviceAccessId()).isEqualTo("access-88");
        assertThat(detail.merchantHandle()).isEqualTo("merchant_dev_4");
        assertThat(detail.merchantDocumentMasked()).isEqualTo("**********0144");
        assertThat(detail.deviceWarning()).isEqualTo("installments is empty");
        assertThat(detail.tapPaymentMethod()).isEqualTo(TapPaymentMethodEnum.CREDIT);
        assertThat(detail.installments()).isEqualTo(3);

        assertApiCode(() -> orderService.closeByOrderId(order.getId(), s.owner, null),
                OrderPaymentService.CODE_BALANCE_DUE);
    }

    @Test
    void missingOrDivergentOrderIdIsRejectedAuditedAndKeepsTheReservation() {
        Shop s = shop();
        OrderModel order = s.open();
        UUID id = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.owner, null).paymentId();

        assertApiCode(() -> payments.reportDevice(order.getId(), id,
                        new TapDeviceReportRequest(null, "NSU-1", "AUT-1"), s.owner, null),
                OrderPaymentService.CODE_TAP_ORDER_ID_MISMATCH);
        assertApiCode(() -> payments.reportDevice(order.getId(), id,
                        new TapDeviceReportRequest(UUID.randomUUID().toString(), "NSU-1", "AUT-1"), s.owner, null),
                OrderPaymentService.CODE_TAP_ORDER_ID_MISMATCH);

        var payment = paymentRepository.findById(id).orElseThrow();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatusEnum.PENDING);
        assertThat(payment.getTransactionNsu()).isNull();
        assertMoney(payments.summary(order.getId(), s.owner, null).pendingAmount(), "10.00");

        var rejections = auditRepository.findAllByOrder_IdOrderByOccurredAtAsc(order.getId()).stream()
                .filter(e -> e.getAction() == OrderAuditActionEnum.TAP_DEVICE_REPORT_REJECTED).toList();
        assertThat(rejections).hasSize(2);
        assertThat(rejections).extracting(e -> e.getReason())
                .containsExactly("order_id ausente", "order_id divergente da tentativa");

        // O retorno correto ainda é aceito depois.
        payments.reportDevice(order.getId(), id, report(id, "NSU-1", "AUT-1"), s.owner, null);
        assertThat(paymentRepository.findById(id).orElseThrow().getStatus())
                .isEqualTo(PaymentStatusEnum.DEVICE_REPORTED);
    }

    @Test
    void duplicatedDeviceReportIsIdempotent() {
        Shop s = shop();
        OrderModel order = s.open();
        UUID id = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.owner, null).paymentId();

        payments.reportDevice(order.getId(), id, report(id, "NSU-1", "AUT-1"), s.owner, null);
        var again = payments.reportDevice(order.getId(), id, report(id, "NSU-1", "AUT-1"), s.owner, null);

        assertMoney(again.pendingAmount(), "10.00");
        assertThat(auditRepository.findAllByOrder_IdOrderByOccurredAtAsc(order.getId()))
                .filteredOn(e -> e.getAction() == OrderAuditActionEnum.TAP_DEVICE_REPORTED).hasSize(1);
        assertThat(incidentRepository.findAllByPayment_IdOrderByReportedAtAsc(id)).isEmpty();
    }

    @Test
    void waiterNeverSeesTapMetadataAndLegacyTapRowsStayCompatible() {
        Shop s = shop();
        OrderModel order = s.open();
        // Linha como a rota antiga gravava (V5/V6): DEVICE_REPORTED direto, sem
        // modalidade, parcelas, conta enviada nem metadados (NULL).
        UUID legacyId = UUID.randomUUID();
        jdbc.update("""
                insert into order_payments (id, order_id, establishment_id, method, provider, status, amount,
                    created_by, created_at, reported_at)
                values (?, ?, ?, 'INFINITEPAY_TAP', 'INFINITEPAY', 'DEVICE_REPORTED', 5.00, ?, now(), now())
                """, legacyId, order.getId(), s.establishment.getId(),
                userRepository.findByEmail(s.owner).orElseThrow().getId());
        var legacyDetail = payments.detail(order.getId(), legacyId, s.owner, null);
        assertThat(legacyDetail.tapPaymentMethod()).isNull();
        assertThat(legacyDetail.installments()).isNull();
        assertThat(legacyDetail.cardBrand()).isNull();
        assertThat(legacyDetail.deviceIncidents()).isEmpty();
        assertMoney(payments.summary(order.getId(), s.owner, null).pendingAmount(), "5.00");
        // Linhas antigas já em DEVICE_REPORTED continuam conciliáveis.
        payments.confirm(order.getId(), legacyId, s.owner, null);

        var start = payments.startTap(order.getId(), credit("12.00", 2), s.owner, null);
        payments.reportDevice(order.getId(), start.paymentId(), new TapDeviceReportRequest(start.reference(),
                "NSU-SECRET", "AUT-SECRET", "visa", "user-secret", "access-secret", "handle-secret",
                "12345678000199", "warning-secret"), s.owner, null);

        CashPaymentRequest request = new CashPaymentRequest(new BigDecimal("1.00"), new BigDecimal("1.00"),
                UUID.randomUUID());
        var first = payments.registerCash(order.getId(), request, s.waiter, null).summary();
        var replay = payments.registerCash(order.getId(), request, s.waiter, null).summary();
        var view = payments.summary(order.getId(), s.waiter, null);

        for (var summary : List.of(first, replay, view)) {
            assertThat(summary.payments()).extracting(p -> p.method()).containsOnly(PaymentMethodEnum.CASH);
            assertThat(summary.payments()).allSatisfy(p -> {
                assertThat(p.tapPaymentMethod()).isNull();
                assertThat(p.installments()).isNull();
            });
            assertThat(summary.toString()).doesNotContain("SECRET").doesNotContain("secret")
                    .doesNotContain("visa").doesNotContain("12345678000199").doesNotContain("CREDIT");
            assertMoney(summary.paidAmount(), "6.00");
            assertMoney(summary.pendingAmount(), "12.00");
        }
    }

    // ---------- configuração InfinitePay por estabelecimento (V8) ----------

    @Test
    void ownerCreatesUpdatesAndReadsMaskedConfigWhileWaiterAndOutsidersAreBlocked() {
        Shop s = shop();
        Shop other = shop();
        infinitePayConfigs.delete(s.account);
        UUID est = s.establishment.getId();

        assertApiCode(() -> configService.get(est, s.owner), InfinitePayConfigService.CODE_NOT_CONFIGURED);

        var created = configService.upsert(est, new InfinitePayConfigRequest("meu_bar", "27.346.981/0001-44"), s.owner);
        assertThat(created.handle()).isEqualTo("meu_bar");
        assertThat(created.docNumberMasked()).isEqualTo("**********0144");
        assertThat(created.toString()).doesNotContain("27346981000144");

        var updated = configService.upsert(est, new InfinitePayConfigRequest("meu_bar_2", "123.456.789-09"), s.owner);
        assertThat(updated.id()).isEqualTo(created.id());
        assertThat(updated.handle()).isEqualTo("meu_bar_2");
        assertThat(configService.get(est, s.owner).docNumberMasked()).isEqualTo("*******8909");
        assertThat(cipher.decrypt(infinitePayConfigs.findById(created.id()).orElseThrow().getDocNumber(), est))
                .isEqualTo("12345678909");

        assertApiCode(() -> configService.upsert(est, new InfinitePayConfigRequest("x", "123"), s.owner),
                InfinitePayConfigService.CODE_INVALID_DOC_NUMBER);

        // WAITER e usuário de outro estabelecimento: nem leitura nem escrita.
        for (String outsider : List.of(s.waiter, other.owner, other.waiter)) {
            assertThatThrownBy(() -> configService.get(est, outsider)).isInstanceOf(ResponseStatusException.class);
            assertThatThrownBy(() -> configService.upsert(est,
                    new InfinitePayConfigRequest("hack", "27346981000144"), outsider))
                    .isInstanceOf(ResponseStatusException.class);
            assertThatThrownBy(() -> configService.deactivate(est, outsider))
                    .isInstanceOf(ResponseStatusException.class);
        }

        // Estabelecimentos independentes.
        assertThat(configService.get(other.establishment.getId(), other.owner).handle())
                .isEqualTo(other.account.getHandle());
        assertThat(configService.get(est, s.owner).handle()).isEqualTo("meu_bar_2");

        configService.deactivate(est, s.owner);
        assertApiCode(() -> configService.get(est, s.owner), InfinitePayConfigService.CODE_NOT_CONFIGURED);
        assertThat(infinitePayConfigs.findById(created.id())).isPresent();
    }

    @Test
    void tapStartUsesTheEstablishmentAccountAndKeepsTheSnapshotAfterChanges() {
        Shop s = shop();
        Shop other = shop();
        OrderModel order = s.open();

        var start = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.owner, null);
        assertThat(start.handle()).isEqualTo(s.account.getHandle()).isNotEqualTo(other.account.getHandle());
        assertThat(start.docNumber()).isEqualTo("27346981000144");

        // Alteração posterior não muda a tentativa já criada.
        configService.upsert(s.establishment.getId(), new InfinitePayConfigRequest("conta_nova", "12345678909"), s.owner);
        var stored = paymentRepository.findById(start.paymentId()).orElseThrow();
        assertThat(stored.getSentHandle()).isEqualTo(s.account.getHandle());
        assertThat(cipher.decrypt(stored.getSentDocNumber(), s.establishment.getId())).isEqualTo("27346981000144");

        var next = payments.startTap(order.getId(), debit(new BigDecimal("5.00"), null), s.owner, null);
        assertThat(next.handle()).isEqualTo("conta_nova");

        // Dados devolvidos ficam separados dos enviados; divergência só é sinalizada.
        payments.reportDevice(order.getId(), start.paymentId(), new TapDeviceReportRequest(start.reference(),
                "NSU-1", "AUT-1", "visa", "u", "a", "outra_conta", "11.111.111/0001-11", null), s.owner, null);
        var detail = payments.detail(order.getId(), start.paymentId(), s.owner, null);
        assertThat(detail.sentHandle()).isEqualTo(s.account.getHandle());
        assertThat(detail.sentDocNumberMasked()).isEqualTo("**********0144");
        assertThat(detail.merchantHandle()).isEqualTo("outra_conta");
        assertThat(detail.merchantDocumentMasked()).isEqualTo("**********0111");
        assertThat(detail.handleMatches()).isFalse();
        assertThat(detail.documentMatches()).isFalse();
        assertThat(detail.status()).isEqualTo(PaymentStatusEnum.DEVICE_REPORTED);

        payments.reportDevice(order.getId(), next.paymentId(), new TapDeviceReportRequest(next.reference(),
                "NSU-2", "AUT-2", "visa", "u", "a", "conta_nova", "123.456.789-09", null), s.owner, null);
        var matching = payments.detail(order.getId(), next.paymentId(), s.owner, null);
        assertThat(matching.handleMatches()).isTrue();
        assertThat(matching.documentMatches()).isTrue();
        assertThat(matching.status()).isEqualTo(PaymentStatusEnum.DEVICE_REPORTED);
        assertMoney(payments.summary(order.getId(), s.owner, null).paidAmount(), "0.00");

        // WAITER nunca recebe conta enviada nem devolvida, nem em repetição.
        CashPaymentRequest cash = new CashPaymentRequest(new BigDecimal("1.00"), new BigDecimal("1.00"),
                UUID.randomUUID());
        for (var view : List.of(payments.registerCash(order.getId(), cash, s.waiter, null).summary(),
                payments.registerCash(order.getId(), cash, s.waiter, null).summary(),
                payments.summary(order.getId(), s.waiter, null))) {
            assertThat(view.toString()).doesNotContain("conta_nova").doesNotContain("outra_conta")
                    .doesNotContain(s.account.getHandle()).doesNotContain("0144").doesNotContain("8909");
        }
    }

    @Test
    void documentsAreStoredEncryptedPerEstablishmentAndReadableOnlyByTheOwner() {
        Shop s = shop();
        Shop other = shop();
        OrderModel order = s.open();
        UUID est = s.establishment.getId();
        configService.upsert(est, new InfinitePayConfigRequest("meu_bar", "27.346.981/0001-44"), s.owner);

        var start = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.owner, null);
        assertThat(start.docNumber()).isEqualTo("27346981000144");
        payments.reportDevice(order.getId(), start.paymentId(), new TapDeviceReportRequest(start.reference(),
                "NSU-1", "AUT-1", "visa", "u", "a", "meu_bar", "27.346.981/0001-44", null), s.owner, null);

        // No banco: só valores "enc:v1:", sem nenhum dígito do documento em texto.
        String configDoc = jdbc.queryForObject(
                "select doc_number from establishment_infinitepay_configs where establishment_id = ? and active",
                String.class, est);
        var row = jdbc.queryForMap("select sent_doc_number, merchant_document from order_payments where id = ?",
                start.paymentId());
        for (Object stored : List.of(configDoc, row.get("sent_doc_number"), row.get("merchant_document"))) {
            assertThat((String) stored).startsWith("enc:v1:").doesNotContain("27346981000144")
                    .doesNotContain("27.346.981");
        }

        // OWNER: máscara e comparação funcionam sobre os valores decriptados.
        assertThat(configService.get(est, s.owner).docNumberMasked()).isEqualTo("**********0144");
        var detail = payments.detail(order.getId(), start.paymentId(), s.owner, null);
        assertThat(detail.merchantDocumentMasked()).isEqualTo("**********0144");
        assertThat(detail.sentDocNumberMasked()).isEqualTo("**********0144");
        assertThat(detail.documentMatches()).isTrue();

        // O valor de um estabelecimento não decripta no outro.
        assertThatThrownBy(() -> cipher.decrypt(configDoc, other.establishment.getId()))
                .isInstanceOf(ApiException.class);

        // O banco recusa documento em texto (CHECK da V9).
        assertThatThrownBy(() -> jdbc.update(
                "update establishment_infinitepay_configs set doc_number = '27346981000144' where establishment_id = ?",
                est)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                "update order_payments set merchant_document = '27346981000144' where id = ?", start.paymentId()))
                .isInstanceOf(DataIntegrityViolationException.class);

        // WAITER: nada do documento, nem cifrado.
        String waiterView = payments.summary(order.getId(), s.waiter, null).toString();
        assertThat(waiterView).doesNotContain("enc:").doesNotContain("0144").doesNotContain("27.346");
    }

    @Test
    void tapStartWithoutConfigurationFailsWithoutReservation() {
        Shop s = shop();
        OrderModel order = s.open();
        configService.deactivate(s.establishment.getId(), s.owner);

        assertApiCode(() -> payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.owner, null),
                InfinitePayConfigService.CODE_NOT_CONFIGURED);
        assertThat(paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(order.getId())).isEmpty();
        assertThat(auditRepository.findAllByOrder_IdOrderByOccurredAtAsc(order.getId())).isEmpty();
        assertMoney(payments.summary(order.getId(), s.owner, null).availableToPay(), "27.50");

        // Dinheiro segue funcionando normalmente.
        payments.registerCash(order.getId(), cash(null, "30.00"), s.waiter, null);
        orderService.closeByOrderId(order.getId(), s.waiter, null);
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

    // ---------- endurecimento do InfiniteTap (V10) ----------

    @Test
    void confirmRequiresTheDeviceReportAndCancelIsOnlyForPending() {
        Shop s = shop();
        OrderModel order = s.open();

        // PENDING: não confirma; cancela.
        UUID pending = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.owner, null).paymentId();
        assertApiCode(() -> payments.confirm(order.getId(), pending, s.owner, null),
                OrderPaymentService.CODE_TAP_DEVICE_REPORT_REQUIRED);
        assertThat(paymentRepository.findById(pending).orElseThrow().getStatus()).isEqualTo(PaymentStatusEnum.PENDING);
        assertMoney(payments.summary(order.getId(), s.owner, null).paidAmount(), "0.00");
        assertMoney(payments.summary(order.getId(), s.owner, null).pendingAmount(), "10.00");
        var canceled = payments.cancel(order.getId(), pending, "Cliente desistiu", s.owner, null);
        assertMoney(canceled.pendingAmount(), "0.00");
        assertMoney(canceled.availableToPay(), "27.50");

        // DEVICE_REPORTED: não cancela (reserva mantida); confirma.
        UUID reported = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.owner, null).paymentId();
        payments.reportDevice(order.getId(), reported, report(reported, "NSU-1", "AUT-1"), s.owner, null);
        assertApiCode(() -> payments.cancel(order.getId(), reported, "tarde demais", s.owner, null),
                OrderPaymentService.CODE_TAP_CANCEL_NOT_ALLOWED);
        assertThat(paymentRepository.findById(reported).orElseThrow().getStatus())
                .isEqualTo(PaymentStatusEnum.DEVICE_REPORTED);
        assertMoney(payments.summary(order.getId(), s.owner, null).pendingAmount(), "10.00");
        // WAITER continua sem cancelar nem confirmar.
        assertThatThrownBy(() -> payments.cancel(order.getId(), reported, null, s.waiter, null))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> payments.confirm(order.getId(), reported, s.waiter, null))
                .isInstanceOf(ResponseStatusException.class);

        var confirmed = payments.confirm(order.getId(), reported, s.owner, null);
        assertMoney(confirmed.paidAmount(), "10.00");
        assertMoney(confirmed.pendingAmount(), "0.00");

        // Recusa continua valendo para PENDING e para DEVICE_REPORTED.
        UUID rejectedPending = payments.startTap(order.getId(), debit(new BigDecimal("5.00"), null), s.owner, null).paymentId();
        payments.reject(order.getId(), rejectedPending, "App não abriu", s.owner, null);
        assertThat(paymentRepository.findById(rejectedPending).orElseThrow().getStatus())
                .isEqualTo(PaymentStatusEnum.REJECTED);

        assertThat(auditRepository.findAllByOrder_IdOrderByOccurredAtAsc(order.getId()))
                .extracting(e -> e.getAction())
                .containsExactly(OrderAuditActionEnum.TAP_STARTED, OrderAuditActionEnum.TAP_CANCELED,
                        OrderAuditActionEnum.TAP_STARTED, OrderAuditActionEnum.TAP_DEVICE_REPORTED,
                        OrderAuditActionEnum.TAP_CONFIRMED, OrderAuditActionEnum.TAP_STARTED,
                        OrderAuditActionEnum.TAP_REJECTED);
    }

    @Test
    void lateReportsAfterCancelAndRejectAreRecordedOnceWithoutTouchingTheBalance() {
        Shop s = shop();
        OrderModel order = s.open();

        UUID canceled = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.owner, null).paymentId();
        payments.cancel(order.getId(), canceled, "Cliente desistiu", s.owner, null);

        UUID rejected = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.owner, null).paymentId();
        payments.reportDevice(order.getId(), rejected, report(rejected, "NSU-R", "AUT-R"), s.owner, null);
        payments.reject(order.getId(), rejected, "Não consta no extrato", s.owner, null);

        var lateAfterCancel = fullReport(canceled, "NSU-LATE-1", "27.346.981/0001-44");
        assertApiCode(() -> payments.reportDevice(order.getId(), canceled, lateAfterCancel, s.owner, null),
                OrderPaymentService.CODE_TAP_DEVICE_REPORT_LATE);
        assertApiCode(() -> payments.reportDevice(order.getId(), rejected, report(rejected, "NSU-LATE-2", "AUT-2"),
                s.owner, null), OrderPaymentService.CODE_TAP_DEVICE_REPORT_LATE);

        // Mesmo retorno repetido: mesma resposta, nenhum registro novo.
        assertApiCode(() -> payments.reportDevice(order.getId(), canceled, lateAfterCancel, s.owner, null),
                OrderPaymentService.CODE_TAP_DEVICE_REPORT_LATE);

        // Pagamentos e saldo intactos.
        var c = paymentRepository.findById(canceled).orElseThrow();
        assertThat(c.getStatus()).isEqualTo(PaymentStatusEnum.CANCELED);
        assertThat(c.getTransactionNsu()).isNull();
        assertThat(c.getMerchantDocument()).isNull();
        var r = paymentRepository.findById(rejected).orElseThrow();
        assertThat(r.getStatus()).isEqualTo(PaymentStatusEnum.REJECTED);
        assertThat(r.getTransactionNsu()).isEqualTo("NSU-R");
        var summary = payments.summary(order.getId(), s.owner, null);
        assertMoney(summary.paidAmount(), "0.00");
        assertMoney(summary.pendingAmount(), "0.00");
        assertMoney(summary.availableToPay(), "27.50");

        var canceledIncidents = incidentRepository.findAllByPayment_IdOrderByReportedAtAsc(canceled);
        assertThat(canceledIncidents).hasSize(1);
        var incident = canceledIncidents.getFirst();
        assertThat(incident.getKind()).isEqualTo(TapDeviceIncidentKindEnum.LATE);
        assertThat(incident.getPaymentStatus()).isEqualTo(PaymentStatusEnum.CANCELED);
        assertThat(incident.getTransactionNsu()).isEqualTo("NSU-LATE-1");
        assertThat(incident.getAuthorizationCode()).isEqualTo("AUT-X");
        assertThat(incident.getCardBrand()).isEqualTo("visa");
        assertThat(incident.getMerchantDocument()).startsWith("enc:v1:").doesNotContain("27346981000144");
        assertThat(auditRepository.findById(incident.getAuditEvent().getId()).orElseThrow().getAction())
                .isEqualTo(OrderAuditActionEnum.TAP_DEVICE_REPORT_LATE);
        assertThat(incidentRepository.findAllByPayment_IdOrderByReportedAtAsc(rejected))
                .extracting(i -> i.getTransactionNsu()).containsExactly("NSU-LATE-2");
        assertThat(auditRepository.findAllByOrder_IdOrderByOccurredAtAsc(order.getId()))
                .filteredOn(e -> e.getAction() == OrderAuditActionEnum.TAP_DEVICE_REPORT_LATE).hasSize(2);

        // Detalhe do OWNER mostra o incidente, com documento mascarado.
        var detail = payments.detail(order.getId(), canceled, s.owner, null);
        assertThat(detail.deviceIncidents()).singleElement().satisfies(i -> {
            assertThat(i.kind()).isEqualTo(TapDeviceIncidentKindEnum.LATE);
            assertThat(i.transactionNsu()).isEqualTo("NSU-LATE-1");
            assertThat(i.merchantDocumentMasked()).isEqualTo("**********0144");
        });
        assertThat(detail.toString()).doesNotContain("27346981000144").doesNotContain("27.346.981");

        // Retorno tardio chega com a comanda já fechada: registrado, nada muda.
        payments.registerCash(order.getId(), cash(null, "30.00"), s.waiter, null);
        orderService.closeByOrderId(order.getId(), s.owner, null);
        assertApiCode(() -> payments.reportDevice(order.getId(), canceled, report(canceled, "NSU-LATE-3", null),
                s.owner, null), OrderPaymentService.CODE_TAP_DEVICE_REPORT_LATE);
        assertThat(incidentRepository.findAllByPayment_IdOrderByReportedAtAsc(canceled)).hasSize(2);
        assertThat(status(order)).isEqualTo(OrderStatusEnum.CLOSED);
        assertMoney(payments.summary(order.getId(), s.owner, null).paidAmount(), "27.50");
        // WAITER não registra retorno nenhum.
        assertThatThrownBy(() -> payments.reportDevice(order.getId(), canceled, report(canceled, "NSU-W", null),
                s.waiter, null)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void divergentNsuIsRecordedKeepsTheReservationAndSameReportStaysIdempotent() {
        Shop s = shop();
        OrderModel order = s.open();
        UUID id = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.owner, null).paymentId();
        payments.reportDevice(order.getId(), id, fullReport(id, "NSU-1", "27.346.981/0001-44"), s.owner, null);

        // Mesmo retorno: idempotente, sem incidente.
        var same = payments.reportDevice(order.getId(), id, fullReport(id, "NSU-1", "27.346.981/0001-44"), s.owner, null);
        assertMoney(same.pendingAmount(), "10.00");

        // NSU diferente: divergente, registrado uma vez, pagamento e reserva intactos.
        for (int i = 0; i < 2; i++) {
            assertApiCode(() -> payments.reportDevice(order.getId(), id, fullReport(id, "NSU-2", "11.111.111/0001-11"),
                    s.owner, null), OrderPaymentService.CODE_TAP_DEVICE_REPORT_DIVERGENT);
        }
        var stored = paymentRepository.findById(id).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(PaymentStatusEnum.DEVICE_REPORTED);
        assertThat(stored.getTransactionNsu()).isEqualTo("NSU-1");
        assertThat(cipher.decrypt(stored.getMerchantDocument(), s.establishment.getId())).isEqualTo("27.346.981/0001-44");
        var summary = payments.summary(order.getId(), s.owner, null);
        assertMoney(summary.pendingAmount(), "10.00");
        assertMoney(summary.paidAmount(), "0.00");
        assertMoney(summary.availableToPay(), "17.50");
        assertThat(incidentRepository.findAllByPayment_IdOrderByReportedAtAsc(id)).singleElement().satisfies(i -> {
            assertThat(i.getKind()).isEqualTo(TapDeviceIncidentKindEnum.DIVERGENT);
            assertThat(i.getPaymentStatus()).isEqualTo(PaymentStatusEnum.DEVICE_REPORTED);
            assertThat(i.getTransactionNsu()).isEqualTo("NSU-2");
        });

        // Depois da confirmação: o mesmo retorno segue idempotente; outro NSU é divergência.
        payments.confirm(order.getId(), id, s.owner, null);
        assertMoney(payments.reportDevice(order.getId(), id, fullReport(id, "NSU-1", "27.346.981/0001-44"),
                s.owner, null).paidAmount(), "10.00");
        assertApiCode(() -> payments.reportDevice(order.getId(), id, report(id, "NSU-3", null), s.owner, null),
                OrderPaymentService.CODE_TAP_DEVICE_REPORT_DIVERGENT);
        assertThat(incidentRepository.findAllByPayment_IdOrderByReportedAtAsc(id))
                .extracting(i -> i.getPaymentStatus())
                .containsExactly(PaymentStatusEnum.DEVICE_REPORTED, PaymentStatusEnum.CONFIRMED);
        assertThat(paymentRepository.findById(id).orElseThrow().getTransactionNsu()).isEqualTo("NSU-1");
        assertMoney(payments.summary(order.getId(), s.owner, null).paidAmount(), "10.00");
        assertThat(auditRepository.findAllByOrder_IdOrderByOccurredAtAsc(order.getId()))
                .filteredOn(e -> e.getAction() == OrderAuditActionEnum.TAP_DEVICE_REPORT_DIVERGENT).hasSize(2);

        // A divergência continua valendo quando o order_id não bate (recusa de antes, sem incidente).
        assertApiCode(() -> payments.reportDevice(order.getId(), id,
                new TapDeviceReportRequest("outro", "NSU-4", null), s.owner, null),
                OrderPaymentService.CODE_TAP_ORDER_ID_MISMATCH);
        assertThat(incidentRepository.findAllByPayment_IdOrderByReportedAtAsc(id)).hasSize(2);
    }

    @Test
    void merchantDocumentIsMaskedInEveryResponseAndEncryptedInTheIncidents() {
        Shop s = shop();
        OrderModel order = s.open();
        UUID id = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), null), s.owner, null).paymentId();
        payments.reportDevice(order.getId(), id, fullReport(id, "NSU-1", "27.346.981/0001-44"), s.owner, null);
        assertApiCode(() -> payments.reportDevice(order.getId(), id, fullReport(id, "NSU-2", "12.345.678/0001-99"),
                s.owner, null), OrderPaymentService.CODE_TAP_DEVICE_REPORT_DIVERGENT);

        var detail = payments.detail(order.getId(), id, s.owner, null);
        var summary = payments.summary(order.getId(), s.owner, null);
        var confirmed = payments.confirm(order.getId(), id, s.owner, null);
        assertThat(detail.merchantDocumentMasked()).isEqualTo("**********0144");
        assertThat(detail.deviceIncidents()).singleElement()
                .satisfies(i -> assertThat(i.merchantDocumentMasked()).isEqualTo("**********0199"));
        for (Object response : List.of(detail, summary, confirmed)) {
            assertThat(response.toString())
                    .doesNotContain("27346981000144").doesNotContain("27.346.981/0001-44")
                    .doesNotContain("12345678000199").doesNotContain("12.345.678/0001-99")
                    .doesNotContain("enc:");
        }

        // No banco, o documento do incidente só criptografado; texto puro é recusado (CHECK V10).
        UUID incidentId = incidentRepository.findAllByPayment_IdOrderByReportedAtAsc(id).getFirst().getId();
        assertThat(jdbc.queryForObject("select merchant_document from order_payment_device_incidents where id = ?",
                String.class, incidentId)).startsWith("enc:v1:").doesNotContain("12345678000199");
        assertThatThrownBy(() -> jdbc.update(
                "update order_payment_device_incidents set merchant_document = '12345678000199' where id = ?",
                incidentId)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void tapStartReplayReturnsTheOriginalOnlyWithTheSameParameters() {
        Shop s = shop();
        OrderModel order = s.open();
        UUID debitKey = UUID.randomUUID();
        UUID creditKey = UUID.randomUUID();

        var first = payments.startTap(order.getId(), debit(new BigDecimal("10.00"), debitKey), s.owner, null);
        // Mesmos parâmetros (inclusive 10 = 10.00, e sem valor = o já reservado): a original.
        for (TapStartRequest same : List.of(debit(new BigDecimal("10"), debitKey), debit(null, debitKey))) {
            var replay = payments.startTap(order.getId(), same, s.owner, null);
            assertThat(replay.created()).isFalse();
            assertThat(replay.paymentId()).isEqualTo(first.paymentId());
            assertMoney(replay.amount(), "10.00");
        }
        // Outro valor ou outra modalidade: conflito.
        assertApiCode(() -> payments.startTap(order.getId(), debit(new BigDecimal("9.00"), debitKey), s.owner, null),
                OrderPaymentService.CODE_IDEMPOTENCY_KEY_REUSED);
        assertApiCode(() -> payments.startTap(order.getId(),
                        new TapStartRequest(new BigDecimal("10.00"), TapPaymentMethodEnum.CREDIT, 1, debitKey), s.owner, null),
                OrderPaymentService.CODE_IDEMPOTENCY_KEY_REUSED);

        var credit = payments.startTap(order.getId(),
                new TapStartRequest(new BigDecimal("6.00"), TapPaymentMethodEnum.CREDIT, 2, creditKey), s.owner, null);
        assertThat(payments.startTap(order.getId(),
                new TapStartRequest(new BigDecimal("6.00"), TapPaymentMethodEnum.CREDIT, 2, creditKey), s.owner, null)
                .paymentId()).isEqualTo(credit.paymentId());
        // Outras parcelas: conflito.
        assertApiCode(() -> payments.startTap(order.getId(),
                        new TapStartRequest(new BigDecimal("6.00"), TapPaymentMethodEnum.CREDIT, 3, creditKey), s.owner, null),
                OrderPaymentService.CODE_IDEMPOTENCY_KEY_REUSED);

        // Só duas tentativas; reserva de 16,00.
        assertThat(paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(order.getId())).hasSize(2);
        assertMoney(payments.summary(order.getId(), s.owner, null).pendingAmount(), "16.00");

        // Sem clientRequestId: como antes, cada chamada é uma tentativa nova.
        payments.startTap(order.getId(), debit(new BigDecimal("2.00"), null), s.owner, null);
        payments.startTap(order.getId(), debit(new BigDecimal("2.00"), null), s.owner, null);
        assertThat(paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(order.getId())).hasSize(4);
    }

    @Test
    void noServicePathCreatesADeviceReportWithoutAStart() {
        // A rota antiga foi removida junto com o método de serviço: o único caminho
        // até DEVICE_REPORTED é start → device-report, sempre sobre uma tentativa existente.
        assertThat(java.util.Arrays.stream(OrderPaymentService.class.getMethods()).map(java.lang.reflect.Method::getName))
                .doesNotContain("reportTap");

        Shop s = shop();
        OrderModel order = s.open();
        UUID unknown = UUID.randomUUID();
        assertThatThrownBy(() -> payments.reportDevice(order.getId(), unknown, report(unknown, "NSU-1", null),
                s.owner, null)).isInstanceOf(EntityNotFoundException.class);
        assertThat(paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(order.getId())).isEmpty();
    }

    // ---------- contratos do Mobile (MVP) ----------

    @Autowired private com.lucasmaciel404.pdv_api.service.DashboardService dashboardService;
    @Autowired private com.lucasmaciel404.pdv_api.service.TableService tableService;
    @Autowired private com.lucasmaciel404.pdv_api.dto.mapper.TableMapper tableMapper;
    @Autowired private com.lucasmaciel404.pdv_api.service.MeService meService;

    @Test
    void addItemsReturnsTheOrderViewWithFrozenPricesAndServerTotals() {
        Shop s = shop();
        var view = orderService.addItems(s.card1.getCardCode(), s.table1.getId(),
                List.of(new PedidoDTO(s.beer.getId(), 2, new BigDecimal("0.01"))), s.waiter, null);

        // Preço do cliente ignorado; totais do servidor (10% de taxa).
        assertThat(view.tableNumber()).isEqualTo(1);
        assertThat(view.status()).isEqualTo("OPEN");
        assertThat(view.items()).singleElement().satisfies(i -> {
            assertMoney(i.price(), "12.50");
            assertThat(i.quantity()).isEqualTo(2);
            assertThat(i.product().name()).isEqualTo("Cerveja");
        });
        assertMoney(view.subtotalAmount(), "25.00");
        assertMoney(view.serviceFeeAmount(), "2.50");
        assertMoney(view.totalAmount(), "27.50");
        assertThat(view.serviceFeeWaived()).isFalse();

        // Mudança posterior de preço não altera o item já incluído.
        s.beer.setPrice(new BigDecimal("20.00"));
        productRepository.save(s.beer);
        var again = orderService.addItems(s.card1.getCardCode(), s.table1.getId(),
                List.of(new PedidoDTO(s.snack.getId(), 1, null)), s.waiter, null);
        assertThat(again.orderId()).isEqualTo(view.orderId());
        assertThat(again.items()).hasSize(2)
                .filteredOn(i -> i.product().name().equals("Cerveja"))
                .singleElement().satisfies(i -> {
                    assertMoney(i.price(), "12.50");
                    assertMoney(i.product().unitPrice(), "20.00");
                });
        assertMoney(again.totalAmount(), "33.00");

        // Mesmo formato e valores de GET /order/by-card e do resumo financeiro.
        var byCard = orderService.getOrderByCardId(s.card1.getCardCode(), s.waiter, null);
        assertThat(byCard.orderId()).isEqualTo(again.orderId());
        assertThat(byCard.items()).extracting(i -> i.id()).containsExactlyInAnyOrderElementsOf(
                again.items().stream().map(i -> i.id()).toList());
        assertMoney(byCard.subtotalAmount(), again.subtotalAmount().toPlainString());
        assertMoney(byCard.serviceFeeAmount(), again.serviceFeeAmount().toPlainString());
        assertMoney(byCard.totalAmount(), again.totalAmount().toPlainString());
        assertMoney(payments.summary(UUID.fromString(again.orderId()), s.owner, null).total(), "33.00");
    }

    @Test
    void orderViewFollowsTheFrozenFeeAndTheWaiverLikeTheFinancialSummary() {
        Shop s = shop();
        OrderModel order = s.open();

        // Primeiro pagamento congela 10%; mudar o padrão depois não muda a comanda.
        payments.registerCash(order.getId(), cash("5.00", "5.00"), s.waiter, null);
        s.establishment.setDefaultServiceFeePercentage(new BigDecimal("20.00"));
        establishmentRepository.save(s.establishment);
        var frozen = orderService.getOrderByCardId(s.card1.getCardCode(), s.waiter, null);
        assertMoney(frozen.serviceFeePercentage(), "10.00");
        assertMoney(frozen.totalAmount(), "27.50");
        assertMoney(frozen.totalAmount(), payments.summary(order.getId(), s.owner, null).total().toPlainString());

        // Dispensa da taxa (OWNER): a visão da comanda acompanha.
        payments.setServiceFeeWaiver(order.getId(), true, s.owner, null);
        var waived = orderService.getOrderByCardId(s.card1.getCardCode(), s.waiter, null);
        assertThat(waived.serviceFeeWaived()).isTrue();
        assertMoney(waived.serviceFeeAmount(), "0.00");
        assertMoney(waived.totalAmount(), "25.00");
        assertMoney(payments.summary(order.getId(), s.owner, null).total(), "25.00");
    }

    @Test
    void tableListShowsOccupancyOnlyForTheOwnEstablishment() {
        Shop s = shop();
        Shop other = shop();
        OrderModel order = s.open();
        other.open();

        var tables = tableService.findByEstablishmentId(s.establishment.getId(), s.waiter);
        var openOrders = tableService.openOrdersByTable(tables);
        var response = tables.stream().map(t -> tableMapper.toResponse(t, openOrders.get(t.getId()))).toList();

        assertThat(response).extracting(r -> r.establishmentId()).containsOnly(s.establishment.getId());
        assertThat(response).extracting(r -> r.id())
                .containsExactlyInAnyOrder(s.table1.getId(), s.table2.getId());
        assertThat(response).filteredOn(r -> r.id().equals(s.table1.getId())).singleElement().satisfies(r -> {
            assertThat(r.occupied()).isTrue();
            assertThat(r.openOrderId()).isEqualTo(order.getId());
        });
        assertThat(response).filteredOn(r -> r.id().equals(s.table2.getId())).singleElement().satisfies(r -> {
            assertThat(r.occupied()).isFalse();
            assertThat(r.openOrderId()).isNull();
        });

        // Comanda fechada não ocupa a mesa.
        payments.registerCash(order.getId(), cash(null, "30.00"), s.waiter, null);
        orderService.closeByOrderId(order.getId(), s.waiter, null);
        assertThat(tableService.openOrdersByTable(tables)).doesNotContainKey(s.table1.getId());

        // Mesas de outro estabelecimento: acesso negado.
        assertThatThrownBy(() -> tableService.findByEstablishmentId(other.establishment.getId(), s.owner))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void meReturnsTheSubscriptionStateOfEachMembership() {
        Shop a = shop();
        Shop b = shop();
        Shop unrelated = shop();
        // O OWNER de A também é WAITER em B, cuja assinatura foi cancelada.
        UserModel dual = userRepository.findByEmail(a.owner).orElseThrow();
        UserEstablishment link = new UserEstablishment();
        link.setUser(dual);
        link.setEstablishment(b.establishment);
        link.setRole(UserRoleEnum.WAITER);
        linkRepository.save(link);
        jdbc.update("update establishment_subscriptions set stripe_status = 'canceled', status_event_at = now() "
                + "where establishment_id = ?", b.establishment.getId());

        var me = meService.getMe(a.owner);
        assertThat(me.email()).isEqualTo(a.owner);
        assertThat(me.establishments()).extracting(m -> m.establishmentId())
                .containsExactlyInAnyOrder(a.establishment.getId(), b.establishment.getId())
                .doesNotContain(unrelated.establishment.getId());
        assertThat(me.establishments()).filteredOn(m -> m.establishmentId().equals(a.establishment.getId()))
                .singleElement().satisfies(m -> {
                    assertThat(m.role()).isEqualTo(UserRoleEnum.OWNER);
                    assertThat(m.subscription().access())
                            .isEqualTo(com.lucasmaciel404.pdv_api.service.subscription.SubscriptionAccess.OPERATIONAL);
                });
        assertThat(me.establishments()).filteredOn(m -> m.establishmentId().equals(b.establishment.getId()))
                .singleElement().satisfies(m -> {
                    assertThat(m.role()).isEqualTo(UserRoleEnum.WAITER);
                    assertThat(m.subscription().access())
                            .isEqualTo(com.lucasmaciel404.pdv_api.service.subscription.SubscriptionAccess.RESTRICTED);
                    assertThat(m.subscription().stripeStatus()).isEqualTo("canceled");
                });
        assertThat(me.pendingSubscription()).isNull();
        assertThat(me.toString()).doesNotContain("sub_").doesNotContain("not-used");

        // O WAITER de B só vê o próprio vínculo.
        assertThat(meService.getMe(b.waiter).establishments()).singleElement()
                .satisfies(m -> assertThat(m.establishmentId()).isEqualTo(b.establishment.getId()));
    }

    @Test
    void dashboardUsesFrozenTotalsGroupedByClosingDate() {
        Shop s = shop();   // taxa de 10%

        // 1) Com taxa, criada há 2 dias e fechada hoje: 27,50.
        OrderModel o1 = s.open();
        payments.registerCash(o1.getId(), cash(null, "30.00"), s.waiter, null);
        orderService.closeByOrderId(o1.getId(), s.waiter, null);
        jdbc.update("update orders set created_at = created_at - interval '2 days' where id = ?", o1.getId());

        // 2) Taxa dispensada: 12,50 em vez de 13,75.
        OrderModel o2 = s.openSecond();
        payments.setServiceFeeWaiver(o2.getId(), true, s.owner, null);
        payments.registerCash(o2.getId(), cash(null, "20.00"), s.waiter, null);
        orderService.closeByOrderId(o2.getId(), s.waiter, null);

        // 3) Parcial em dinheiro + InfiniteTap confirmado, fechada ontem: 27,50.
        OrderModel o3 = s.open();
        payments.registerCash(o3.getId(), cash("10.00", "10.00"), s.waiter, null);
        reportedTap(o3, "17.50", "NSU-DASH", "AUT-DASH", s.owner);
        payments.confirm(o3.getId(), paymentOf(o3, PaymentMethodEnum.INFINITEPAY_TAP), s.owner, null);
        orderService.closeByOrderId(o3.getId(), s.owner, null);
        jdbc.update("update orders set closed_at = closed_at - interval '1 day', created_at = created_at - interval '1 day' "
                + "where id = ?", o3.getId());

        // 4) Aberta com Tap PENDING: não é venda finalizada nem dinheiro recebido.
        OrderModel o4 = s.openSecond();
        payments.startTap(o4.getId(), debit(null, null), s.owner, null);

        var today = dashboardService.getDashboard(s.establishment.getId(), "today", s.owner);
        assertMoney(today.revenue(), "40.00");
        assertThat(today.completedOrders()).isEqualTo(2);
        assertMoney(today.averageTicket(), "20.00");

        var week = dashboardService.getDashboard(s.establishment.getId(), "7d", s.owner);
        assertMoney(week.revenue(), "67.50");
        assertThat(week.completedOrders()).isEqualTo(3);
        java.time.LocalDate now = java.time.LocalDate.now();
        java.util.Map<String, BigDecimal> byDay = new java.util.HashMap<>();
        week.salesByDay().forEach(d -> byDay.put(d.date(), d.revenue()));
        assertMoney(byDay.get(now.toString()), "40.00");
        assertMoney(byDay.get(now.minusDays(1).toString()), "27.50");
        assertMoney(byDay.get(now.minusDays(2).toString()), "0.00");   // dia da criação de o1
        // Produtos: quantidade e valor dos itens (sem taxa), sem a comanda aberta.
        assertThat(week.topProducts()).singleElement().satisfies(p -> {
            assertThat(p.name()).isEqualTo("Cerveja");
            assertThat(p.quantity()).isEqualTo(5);
            assertMoney(p.revenue(), "62.50");
        });

        // Sem taxa de serviço.
        Shop noFee = shop();
        noFee.establishment.setDefaultServiceFeePercentage(BigDecimal.ZERO);
        establishmentRepository.save(noFee.establishment);
        OrderModel o5 = noFee.open();
        payments.registerCash(o5.getId(), cash(null, "25.00"), noFee.waiter, null);
        orderService.closeByOrderId(o5.getId(), noFee.waiter, null);
        var noFeeToday = dashboardService.getDashboard(noFee.establishment.getId(), "today", noFee.owner);
        assertMoney(noFeeToday.revenue(), "25.00");
        assertThat(noFeeToday.completedOrders()).isEqualTo(1);

        // Somente o OWNER do próprio estabelecimento.
        assertThatThrownBy(() -> dashboardService.getDashboard(s.establishment.getId(), "today", s.waiter))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> dashboardService.getDashboard(s.establishment.getId(), "today", noFee.owner))
                .isInstanceOf(ResponseStatusException.class);
    }

    // ---------- helpers ----------

    private static TapDeviceReportRequest fullReport(UUID paymentId, String nsu, String document) {
        return new TapDeviceReportRequest(paymentId.toString(), nsu, "AUT-X", "visa", "user-1", "access-1",
                "handle_1", document, null);
    }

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

    private static TapStartRequest debit(BigDecimal amount, UUID requestId) {
        return new TapStartRequest(amount, TapPaymentMethodEnum.DEBIT, null, requestId);
    }

    private static TapStartRequest credit(String amount, Integer installments) {
        return new TapStartRequest(new BigDecimal(amount), TapPaymentMethodEnum.CREDIT, installments, null);
    }

    private static TapDeviceReportRequest report(UUID paymentId, String nsu, String aut) {
        return new TapDeviceReportRequest(paymentId.toString(), nsu, aut);
    }

    /** Fluxo completo até DEVICE_REPORTED: start (débito) + retorno do app. */
    private OrderFinancialSummaryResponse reportedTap(OrderModel order, String amount, String nsu, String aut,
                                                      String owner) {
        UUID id = payments.startTap(order.getId(), debit(new BigDecimal(amount), null), owner, null).paymentId();
        return payments.reportDevice(order.getId(), id, report(id, nsu, aut), owner, null);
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
        s.account = account(s, "loja_" + suffix, "27346981000144");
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

    /** Conta InfinitePay ativa do estabelecimento, como o OWNER configuraria. */
    private com.lucasmaciel404.pdv_api.model.EstablishmentInfinitePayConfig account(Shop s, String handle, String doc) {
        var config = new com.lucasmaciel404.pdv_api.model.EstablishmentInfinitePayConfig();
        config.setEstablishment(s.establishment);
        config.setHandle(handle);
        config.setDocNumber(cipher.encrypt(doc, s.establishment.getId()));
        config.setActive(true);
        config.setUpdatedBy(userRepository.findByEmail(s.owner).orElseThrow());
        config.setCreatedAt(Instant.now());
        config.setUpdatedAt(Instant.now());
        return infinitePayConfigs.save(config);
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
        com.lucasmaciel404.pdv_api.model.EstablishmentInfinitePayConfig account;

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
