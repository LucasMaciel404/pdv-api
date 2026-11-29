package com.lucasmaciel404.pdv_api.database;

import com.lucasmaciel404.pdv_api.dto.PedidoDTO;
import com.lucasmaciel404.pdv_api.dto.enums.model.TableStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TapPaymentMethodEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.request.CashPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.request.RefundRequest;
import com.lucasmaciel404.pdv_api.dto.request.TapDeviceReportRequest;
import com.lucasmaciel404.pdv_api.dto.request.TapStartRequest;
import com.lucasmaciel404.pdv_api.dto.response.DashboardResponse;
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
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.repository.ProductRepository;
import com.lucasmaciel404.pdv_api.repository.TableRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.service.DashboardService;
import com.lucasmaciel404.pdv_api.service.OrderService;
import com.lucasmaciel404.pdv_api.service.crypto.DocumentCipher;
import com.lucasmaciel404.pdv_api.service.payment.OrderPaymentService;
import com.lucasmaciel404.pdv_api.service.payment.OrderRefundService;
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
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Dashboard com estornos (V13) em PostgreSQL 16.15 descartável: o bruto
 * ({@code revenue}) continua sendo o total das comandas fechadas; só estornos
 * CONFIRMED reduzem o líquido ({@code netRevenue}); PENDING aparece à parte e
 * FAILED/CANCELED não contam. Pagamentos e totais das comandas não mudam.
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
class DashboardRefundIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private DashboardService dashboard;
    @Autowired private OrderService orderService;
    @Autowired private OrderPaymentService payments;
    @Autowired private OrderRefundService refunds;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderPaymentRepository paymentRepository;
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

    @Test
    void withoutRefundsNetEqualsGross() {
        Shop s = shop();
        s.cashSale();

        DashboardResponse d = today(s);
        assertMoney(d.revenue(), "27.50");
        assertMoney(d.refundedAmount(), "0.00");
        assertMoney(d.pendingRefundAmount(), "0.00");
        assertMoney(d.netRevenue(), "27.50");
        assertThat(d.completedOrders()).isEqualTo(1);
        assertMoney(todayRow(d).revenue(), "27.50");
        assertMoney(todayRow(d).netRevenue(), "27.50");
    }

    @Test
    void aConfirmedPartialRefundReducesOnlyTheNetValue() {
        Shop s = shop();
        Sale sale = s.cashSale();
        confirmed(s, sale, "10.00");

        DashboardResponse d = today(s);
        assertMoney(d.revenue(), "27.50");
        assertMoney(d.averageTicket(), "27.50");
        assertMoney(d.refundedAmount(), "10.00");
        assertMoney(d.netRevenue(), "17.50");
        assertMoney(todayRow(d).netRevenue(), "17.50");

        // Nada muda na comanda nem no pagamento.
        OrderModel order = orderRepository.findById(sale.order()).orElseThrow();
        assertMoney(order.getTotalAmount(), "27.50");
        assertMoney(paymentRepository.findById(sale.payment()).orElseThrow().getAmount(), "27.50");
    }

    @Test
    void aFullConfirmedRefundZeroesTheNetValue() {
        Shop s = shop();
        Sale sale = s.cashSale();
        confirmed(s, sale, null);

        DashboardResponse d = today(s);
        assertMoney(d.revenue(), "27.50");
        assertMoney(d.refundedAmount(), "27.50");
        assertMoney(d.netRevenue(), "0.00");
        assertThat(d.completedOrders()).isEqualTo(1);
    }

    @Test
    void aPendingRefundIsShownButNotDeducted() {
        Shop s = shop();
        Sale sale = s.cashSale();
        refunds.request(sale.order(), sale.payment(), refund("5.00"), s.owner, null);

        DashboardResponse d = today(s);
        assertMoney(d.pendingRefundAmount(), "5.00");
        assertMoney(d.refundedAmount(), "0.00");
        assertMoney(d.netRevenue(), "27.50");
    }

    @Test
    void failedAndCanceledRefundsDoNotCount() {
        Shop s = shop();
        Sale sale = s.cashSale();
        var failed = refunds.request(sale.order(), sale.payment(), refund("5.00"), s.owner, null).refund();
        refunds.fail(sale.order(), failed.id(), "não realizado", s.owner, null);
        var canceled = refunds.request(sale.order(), sale.payment(), refund("7.00"), s.owner, null).refund();
        refunds.cancel(sale.order(), canceled.id(), null, s.owner, null);

        DashboardResponse d = today(s);
        assertMoney(d.refundedAmount(), "0.00");
        assertMoney(d.pendingRefundAmount(), "0.00");
        assertMoney(d.netRevenue(), "27.50");
    }

    @Test
    void severalPaymentsAndRefundsAddUpOnlyForThePeriodAndTheEstablishment() {
        Shop s = shop();

        // Comanda 1: dinheiro, dois estornos confirmados e um pendente.
        Sale cash = s.cashSale();
        confirmed(s, cash, "5.00");
        confirmed(s, cash, "2.50");
        refunds.request(cash.order(), cash.payment(), refund("3.00"), s.owner, null);

        // Comanda 2: Tap de 10,00 + dinheiro de 17,50; estorno do Tap confirmado e um do dinheiro falho.
        OrderModel mixed = s.open();
        UUID tap = payments.startTap(mixed.getId(), debit("10.00"), s.owner, null).paymentId();
        payments.reportDevice(mixed.getId(), tap, report(tap), s.owner, null);
        payments.confirm(mixed.getId(), tap, s.owner, null);
        payments.registerCash(mixed.getId(), cash(null, "17.50"), s.waiter, null);
        orderService.closeByOrderId(mixed.getId(), s.waiter, null);
        UUID mixedCash = paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(mixed.getId()).stream()
                .filter(p -> !p.getId().equals(tap)).findFirst().orElseThrow().getId();
        confirmed(s, new Sale(mixed.getId(), tap), null);
        var failed = refunds.request(mixed.getId(), mixedCash, refund("4.00"), s.owner, null).refund();
        refunds.fail(mixed.getId(), failed.id(), "cliente não voltou", s.owner, null);

        // Comanda 3: fechada há 40 dias (fora do período), com estorno confirmado.
        Sale old = s.cashSale();
        confirmed(s, old, "1.00");
        jdbc.update("UPDATE orders SET closed_at = closed_at - interval '40 days' WHERE id = ?", old.order());

        // Outro estabelecimento, com estorno confirmado: não aparece aqui.
        Shop other = shop();
        confirmed(other, other.cashSale(), "9.00");

        DashboardResponse d = today(s);
        assertThat(d.completedOrders()).isEqualTo(2);
        assertMoney(d.revenue(), "55.00");
        assertMoney(d.averageTicket(), "27.50");
        assertMoney(d.refundedAmount(), "17.50");   // 5,00 + 2,50 + 10,00
        assertMoney(d.pendingRefundAmount(), "3.00");
        assertMoney(d.netRevenue(), "37.50");
        assertMoney(todayRow(d).netRevenue(), "37.50");

        DashboardResponse month = dashboard.getDashboard(s.establishment.getId(), "30d", s.owner);
        assertMoney(month.refundedAmount(), "17.50");

        assertMoney(today(other).netRevenue(), "18.50");
    }

    // ---------------------------------------------------------------------
    // Auxiliares
    // ---------------------------------------------------------------------

    record Sale(UUID order, UUID payment) {
    }

    private DashboardResponse today(Shop s) {
        return dashboard.getDashboard(s.establishment.getId(), "today", s.owner);
    }

    private static DashboardResponse.SaleByDay todayRow(DashboardResponse d) {
        return d.salesByDay().stream().filter(r -> r.date().equals(LocalDate.now().toString()))
                .findFirst().orElseThrow();
    }

    private void confirmed(Shop s, Sale sale, String amount) {
        var r = refunds.request(sale.order(), sale.payment(), refund(amount), s.owner, null).refund();
        refunds.confirm(sale.order(), r.id(), null, s.owner, null);
    }

    private static RefundRequest refund(String amount) {
        return new RefundRequest(amount != null ? new BigDecimal(amount) : null, "teste", null);
    }

    private static CashPaymentRequest cash(String amount, String received) {
        return new CashPaymentRequest(amount != null ? new BigDecimal(amount) : null, new BigDecimal(received), null);
    }

    private static TapStartRequest debit(String amount) {
        return new TapStartRequest(new BigDecimal(amount), TapPaymentMethodEnum.DEBIT, null, null);
    }

    private static TapDeviceReportRequest report(UUID paymentId) {
        return new TapDeviceReportRequest(paymentId.toString(), "NSU-" + paymentId.toString().substring(0, 6), "AUT");
    }

    private static void assertMoney(BigDecimal actual, String expected) {
        assertThat(actual).isEqualByComparingTo(expected);
    }

    private Shop shop() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Shop s = new Shop();

        Establishment e = new Establishment();
        e.setName("Bar " + suffix);
        e.setActive(true);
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
        TableModel table = new TableModel();
        table.setNumber(1);
        table.setStatus(TableStatusEnum.OPEN);
        table.setEstablishment(s.establishment);
        s.table = tableRepository.save(table);
        CardModel card = new CardModel();
        card.setCardCode("NFC-" + suffix);
        card.setEstablishment(s.establishment);
        s.card = cardRepository.save(card);
        ProductModel beer = new ProductModel();
        beer.setName("Cerveja");
        beer.setPrice(new BigDecimal("12.50"));
        beer.setEstablishment(s.establishment);
        s.beer = productRepository.save(beer);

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

    class Shop {
        Establishment establishment;
        String owner;
        String waiter;
        TableModel table;
        CardModel card;
        ProductModel beer;

        OrderModel open() {
            return orderService.addItemsToOrder(card.getCardCode(), table.getId(),
                    List.of(new PedidoDTO(beer.getId(), 2, null)), waiter, null);
        }

        Sale cashSale() {
            OrderModel order = open();
            payments.registerCash(order.getId(), cash(null, "30.00"), waiter, null);
            orderService.closeByOrderId(order.getId(), waiter, null);
            return new Sale(order.getId(),
                    paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(order.getId()).getFirst().getId());
        }
    }
}
