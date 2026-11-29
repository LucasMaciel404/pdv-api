package com.lucasmaciel404.pdv_api.database;

import com.lucasmaciel404.pdv_api.dto.PedidoDTO;
import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TableStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TapPaymentMethodEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.request.CashPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.request.TapDeviceReportRequest;
import com.lucasmaciel404.pdv_api.dto.request.TapStartRequest;
import com.lucasmaciel404.pdv_api.dto.response.OrderCancellationResponse;
import com.lucasmaciel404.pdv_api.dto.response.OrderFinancialSummaryResponse;
import com.lucasmaciel404.pdv_api.dto.response.OrderHistoryItemResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.CardModel;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.EstablishmentInfinitePayConfig;
import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.ProductModel;
import com.lucasmaciel404.pdv_api.model.TableModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.CardRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentInfinitePayConfigRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.repository.OrderItemsRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentDeviceIncidentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.repository.ProductRepository;
import com.lucasmaciel404.pdv_api.repository.TableRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.service.EstablishmentServiceFeeService;
import com.lucasmaciel404.pdv_api.service.OrderHistoryService;
import com.lucasmaciel404.pdv_api.service.OrderService;
import com.lucasmaciel404.pdv_api.service.crypto.DocumentCipher;
import com.lucasmaciel404.pdv_api.service.payment.OrderPaymentService;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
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
 * Cancelamento de comanda em PostgreSQL 16.15 descartável (todas as
 * migrations até a V12, Hibernate em validate): registro, proteção
 * financeira, liberação de mesa e cartão, bloqueio das demais operações e
 * corridas com pagamentos.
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
class OrderCancellationIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private OrderService orderService;
    @Autowired private OrderPaymentService payments;
    @Autowired private OrderHistoryService history;
    @Autowired private EstablishmentServiceFeeService serviceFee;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderItemsRepository itemsRepository;
    @Autowired private OrderPaymentRepository paymentRepository;
    @Autowired private OrderPaymentDeviceIncidentRepository incidentRepository;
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
    // Cancelamento e registro
    // ---------------------------------------------------------------------

    @Test
    void waiterCancelsRecordingWhenWhoAndWhyKeepingItemsAndValues() {
        Shop s = shop();
        OrderModel order = s.open();
        long items = itemsRepository.findAllByOrder_Id(order.getId()).size();
        Instant before = Instant.now();

        OrderCancellationResponse canceled =
                orderService.cancelByOrderId(order.getId(), "  Cliente desistiu  ", s.waiter, null);

        assertThat(canceled.status()).isEqualTo(OrderStatusEnum.CANCELED);
        assertThat(canceled.cancelReason()).isEqualTo("Cliente desistiu");
        assertThat(canceled.canceledByUserId()).isEqualTo(userId(s.waiter));
        assertThat(canceled.canceledByName()).isEqualTo(s.waiterName);
        assertThat(canceled.canceledAt()).isAfterOrEqualTo(before.minusSeconds(1));
        assertThat(canceled.tableNumber()).isEqualTo(1);
        assertThat(canceled.cardCode()).isEqualTo(s.card1.getCardCode());
        assertMoney(canceled.totalAmount(), "27.50");

        // Persistido: status, registro e os valores do momento; itens intactos.
        var row = jdbc.queryForMap("SELECT status, canceled_at, canceled_by, cancel_reason, subtotal_amount,"
                + " service_fee_amount, total_amount FROM orders WHERE id = ?", order.getId());
        assertThat(row.get("status")).isEqualTo("CANCELED");
        assertThat(row.get("canceled_at")).isNotNull();
        assertThat(row.get("canceled_by")).isEqualTo(userId(s.waiter));
        assertThat(row.get("cancel_reason")).isEqualTo("Cliente desistiu");
        assertThat((BigDecimal) row.get("subtotal_amount")).isEqualByComparingTo("25.00");
        assertThat((BigDecimal) row.get("service_fee_amount")).isEqualByComparingTo("2.50");
        assertThat((BigDecimal) row.get("total_amount")).isEqualByComparingTo("27.50");
        assertThat(itemsRepository.findAllByOrder_Id(order.getId())).hasSize((int) items);

        // Resumo: nada a cobrar nem a pagar; valores preservados.
        OrderFinancialSummaryResponse summary = payments.summary(order.getId(), s.owner, null);
        assertThat(summary.status()).isEqualTo(OrderStatusEnum.CANCELED);
        assertMoney(summary.total(), "27.50");
        assertMoney(summary.balanceDue(), "0.00");
        assertMoney(summary.availableToPay(), "0.00");
        assertThat(summary.canClose()).isFalse();

        // Histórico: aparece como cancelada, com o registro.
        OrderHistoryItemResponse item = history.history(s.owner, null, null, null,
                List.of(OrderStatusEnum.CANCELED), 0, 20).content().getFirst();
        assertThat(item.orderId()).isEqualTo(order.getId());
        assertThat(item.cancelReason()).isEqualTo("Cliente desistiu");
        assertThat(item.canceledByName()).isEqualTo(s.waiterName);
        assertThat(item.canceledAt()).isNotNull();
        assertMoney(item.totalAmount(), "27.50");
        assertMoney(item.balanceDue(), "0.00");
    }

    @Test
    void ownerCancelsWithoutReasonAndRepeatingIsIdempotent() {
        Shop s = shop();
        OrderModel order = s.open();

        OrderCancellationResponse first = orderService.cancelByOrderId(order.getId(), null, s.owner, null);
        assertThat(first.cancelReason()).isNull();
        assertThat(first.canceledByUserId()).isEqualTo(userId(s.owner));

        // Repetir (com outro usuário e outro motivo) devolve o cancelamento original.
        OrderCancellationResponse again = orderService.cancelByOrderId(order.getId(), "outro", s.waiter, null);
        assertThat(again.canceledAt()).isEqualTo(first.canceledAt());
        assertThat(again.canceledByUserId()).isEqualTo(userId(s.owner));
        assertThat(again.cancelReason()).isNull();
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus())
                .isEqualTo(OrderStatusEnum.CANCELED);
    }

    @Test
    void cancelingFreesTheTableAndCardForANewOrder() {
        Shop s = shop();
        OrderModel order = s.open();
        orderService.cancelByOrderId(order.getId(), null, s.waiter, null);

        // A mesma mesa e o mesmo cartão abrem uma comanda nova; a cancelada não muda.
        OrderModel next = s.open();
        assertThat(next.getId()).isNotEqualTo(order.getId());
        assertThat(orderService.getOrderByCardId(s.card1.getCardCode(), s.waiter, null).orderId())
                .isEqualTo(next.getId().toString());

        OrderModel canceled = orderRepository.findById(order.getId()).orElseThrow();
        assertThat(canceled.getStatus()).isEqualTo(OrderStatusEnum.CANCELED);
        assertThat(canceled.getTable().getId()).isEqualTo(s.table1.getId());
        assertThat(canceled.getCard().getId()).isEqualTo(s.card1.getId());
        assertThat(itemsRepository.findAllByOrder_Id(order.getId())).hasSize(1);

        // O cartão continua cadastrado e ativo.
        CardModel card = cardRepository.findById(s.card1.getId()).orElseThrow();
        assertThat(card.getActive()).isTrue();
    }

    // ---------------------------------------------------------------------
    // Estado e isolamento
    // ---------------------------------------------------------------------

    @Test
    void closedMissingAndForeignOrdersCannotBeCanceled() {
        Shop s = shop();
        Shop other = shop();
        OrderModel closed = s.open();
        payments.registerCash(closed.getId(), cash(null, "27.50"), s.waiter, null);
        orderService.closeByOrderId(closed.getId(), s.waiter, null);

        assertApiCode(() -> orderService.cancelByOrderId(closed.getId(), null, s.owner, null),
                OrderService.CODE_ORDER_CLOSED);
        OrderModel stillClosed = orderRepository.findById(closed.getId()).orElseThrow();
        assertThat(stillClosed.getStatus()).isEqualTo(OrderStatusEnum.CLOSED);
        assertThat(stillClosed.getCanceledAt()).isNull();
        assertMoney(stillClosed.getTotalAmount(), "27.50");

        assertThatThrownBy(() -> orderService.cancelByOrderId(UUID.randomUUID(), null, s.owner, null))
                .isInstanceOf(EntityNotFoundException.class);

        // Comanda de outro estabelecimento: não encontrada pelo contexto do usuário.
        OrderModel foreign = other.open();
        assertThatThrownBy(() -> orderService.cancelByOrderId(foreign.getId(), null, s.owner, null))
                .isInstanceOf(EntityNotFoundException.class);
        assertApiCode(() -> orderService.cancelByOrderId(foreign.getId(), null, s.owner,
                other.establishment.getId().toString()), "MEMBERSHIP_REQUIRED");
        assertThat(orderRepository.findById(foreign.getId()).orElseThrow().getStatus())
                .isEqualTo(OrderStatusEnum.OPEN);
    }

    // ---------------------------------------------------------------------
    // Proteção financeira
    // ---------------------------------------------------------------------

    @Test
    void aConfirmedPaymentBlocksTheCancellationWithoutTouchingIt() {
        Shop s = shop();
        OrderModel order = s.open();
        payments.registerCash(order.getId(), cash("10.00", "10.00"), s.waiter, null);

        assertApiCode(() -> orderService.cancelByOrderId(order.getId(), null, s.owner, null),
                OrderPaymentService.CODE_ORDER_HAS_CONFIRMED_PAYMENTS);

        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus())
                .isEqualTo(OrderStatusEnum.OPEN);
        assertThat(paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(order.getId()))
                .singleElement().satisfies(p -> {
                    assertThat(p.getStatus()).isEqualTo(PaymentStatusEnum.CONFIRMED);
                    assertMoney(p.getAmount(), "10.00");
                });
        assertMoney(payments.summary(order.getId(), s.owner, null).balanceDue(), "17.50");
    }

    @Test
    void pendingAndReportedTapAttemptsBlockUntilResolved() {
        Shop s = shop();
        OrderModel order = s.open();

        UUID pending = payments.startTap(order.getId(), debit("10.00"), s.owner, null).paymentId();
        assertApiCode(() -> orderService.cancelByOrderId(order.getId(), null, s.waiter, null),
                OrderPaymentService.CODE_ORDER_HAS_PENDING_PAYMENTS);

        payments.reportDevice(order.getId(), pending, report(pending, "NSU-1"), s.owner, null);
        assertApiCode(() -> orderService.cancelByOrderId(order.getId(), null, s.waiter, null),
                OrderPaymentService.CODE_ORDER_HAS_PENDING_PAYMENTS);

        // Recusada na conciliação: terminal, o cancelamento passa.
        payments.reject(order.getId(), pending, "Não consta no extrato", s.owner, null);
        OrderCancellationResponse canceled = orderService.cancelByOrderId(order.getId(), null, s.waiter, null);
        assertThat(canceled.status()).isEqualTo(OrderStatusEnum.CANCELED);

        // Nenhum pagamento foi apagado ou alterado.
        assertThat(paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(order.getId()))
                .singleElement().satisfies(p -> assertThat(p.getStatus()).isEqualTo(PaymentStatusEnum.REJECTED));
    }

    @Test
    void aCanceledTapAttemptIsTerminalAndALateDeviceReportIsStillRecorded() {
        Shop s = shop();
        OrderModel order = s.open();
        UUID attempt = payments.startTap(order.getId(), debit("10.00"), s.owner, null).paymentId();
        payments.cancel(order.getId(), attempt, "Cliente desistiu", s.owner, null);

        orderService.cancelByOrderId(order.getId(), "Mesa foi embora", s.owner, null);

        // Retorno tardio do app InfinitePay: vira incidente, sem alterar nada.
        assertThatThrownBy(() -> payments.reportDevice(order.getId(), attempt, report(attempt, "NSU-LATE"),
                s.owner, null)).isInstanceOf(ApiException.class);
        assertThat(incidentRepository.findAll()).anySatisfy(i ->
                assertThat(i.getPayment().getId()).isEqualTo(attempt));
        assertThat(paymentRepository.findById(attempt).orElseThrow().getStatus())
                .isEqualTo(PaymentStatusEnum.CANCELED);
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus())
                .isEqualTo(OrderStatusEnum.CANCELED);
    }

    // ---------------------------------------------------------------------
    // Nenhuma operação altera a comanda cancelada
    // ---------------------------------------------------------------------

    @Test
    void noOtherOperationChangesACanceledOrder() {
        Shop s = shop();
        OrderModel order = s.open();
        UUID itemId = itemsRepository.findAllByOrder_Id(order.getId()).getFirst().getId();
        orderService.cancelByOrderId(order.getId(), null, s.owner, null);

        assertApiCode(() -> payments.registerCash(order.getId(), cash(null, "50.00"), s.waiter, null),
                OrderPaymentService.CODE_ORDER_NOT_OPEN);
        assertApiCode(() -> payments.startTap(order.getId(), debit("10.00"), s.owner, null),
                OrderPaymentService.CODE_ORDER_NOT_OPEN);
        assertApiCode(() -> payments.setServiceFeeWaiver(order.getId(), true, s.owner, null),
                OrderPaymentService.CODE_ORDER_NOT_OPEN);
        assertThatThrownBy(() -> orderService.closeByOrderId(order.getId(), s.owner, null))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> orderService.deleteItemById(itemId, "x", s.owner, null))
                .isInstanceOf(IllegalStateException.class);

        // Mudar a taxa do estabelecimento não toca na comanda cancelada.
        serviceFee.update(s.establishment.getId(), new BigDecimal("20"), s.owner);

        OrderModel after = orderRepository.findById(order.getId()).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(OrderStatusEnum.CANCELED);
        assertMoney(after.getTotalAmount(), "27.50");
        assertMoney(after.getServiceFeePercentage(), "10.00");
        assertThat(after.isServiceFeeWaived()).isFalse();
        assertThat(itemsRepository.findAllByOrder_Id(order.getId())).hasSize(1);
        assertThat(paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(order.getId())).isEmpty();
        assertMoney(payments.summary(order.getId(), s.owner, null).total(), "27.50");
    }

    // ---------------------------------------------------------------------
    // Concorrência
    // ---------------------------------------------------------------------

    @Test
    void cashPaymentAndCancellationRacingNeverLeaveAPaidCanceledOrder() throws Exception {
        for (int round = 0; round < 5; round++) {
            Shop s = shop();
            OrderModel order = s.open();

            List<Object> outcomes = race(
                    () -> payments.registerCash(order.getId(), cash("10.00", "10.00"), s.waiter, null),
                    () -> orderService.cancelByOrderId(order.getId(), null, s.owner, null));

            assertThat(outcomes).filteredOn(o -> !(o instanceof RuntimeException)).hasSize(1);
            assertPaidOrCanceledNeverBoth(order);
        }
    }

    @Test
    void tapConfirmationAndCancellationRacingNeverLeaveAPaidCanceledOrder() throws Exception {
        for (int round = 0; round < 5; round++) {
            Shop s = shop();
            OrderModel order = s.open();
            UUID attempt = payments.startTap(order.getId(), debit("27.50"), s.owner, null).paymentId();
            payments.reportDevice(order.getId(), attempt, report(attempt, "NSU-" + round), s.owner, null);

            List<Object> outcomes = race(
                    () -> payments.confirm(order.getId(), attempt, s.owner, null),
                    () -> orderService.cancelByOrderId(order.getId(), null, s.waiter, null));

            // A tentativa em andamento (ou já confirmada) sempre impede o cancelamento.
            assertThat(outcomes.get(0)).isInstanceOf(OrderFinancialSummaryResponse.class);
            assertThat(outcomes.get(1)).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode())
                    .isIn(OrderPaymentService.CODE_ORDER_HAS_PENDING_PAYMENTS,
                            OrderPaymentService.CODE_ORDER_HAS_CONFIRMED_PAYMENTS));
            assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus())
                    .isEqualTo(OrderStatusEnum.OPEN);
            assertPaidOrCanceledNeverBoth(order);
        }
    }

    // ---------------------------------------------------------------------
    // Auxiliares
    // ---------------------------------------------------------------------

    private void assertPaidOrCanceledNeverBoth(OrderModel order) {
        Integer paidAndCanceled = jdbc.queryForObject("SELECT count(*) FROM orders o WHERE o.id = ?"
                + " AND o.status = 'CANCELED' AND EXISTS (SELECT 1 FROM order_payments p"
                + " WHERE p.order_id = o.id AND p.status IN ('CONFIRMED', 'PENDING', 'DEVICE_REPORTED'))",
                Integer.class, order.getId());
        assertThat(paidAndCanceled).isZero();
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
        s.waiterName = "waiter-" + suffix;
        s.waiter = member(s.establishment, s.waiterName, UserRoleEnum.WAITER);
        s.table1 = table(s.establishment, 1);
        s.card1 = card(s.establishment, "NFC-1-" + suffix);
        s.beer = product(s.establishment, "Cerveja", "12.50");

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
        String waiterName;
        TableModel table1;
        CardModel card1;
        ProductModel beer;

        /** Comanda do cartão 1 na mesa 1 com 2 cervejas (R$ 27,50 com taxa). */
        OrderModel open() {
            return orderService.addItemsToOrder(card1.getCardCode(), table1.getId(),
                    List.of(new PedidoDTO(beer.getId(), 2, null)), waiter, null);
        }
    }
}
