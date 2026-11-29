package com.lucasmaciel404.pdv_api.database;

import com.lucasmaciel404.pdv_api.dto.PedidoDTO;
import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TableStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.request.CashPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.response.OrderFinancialSummaryResponse;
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
import com.lucasmaciel404.pdv_api.service.EstablishmentServiceFeeService;
import com.lucasmaciel404.pdv_api.service.OrderHistoryService;
import com.lucasmaciel404.pdv_api.service.OrderService;
import com.lucasmaciel404.pdv_api.service.payment.OrderPaymentService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Taxa de serviço configurável em PostgreSQL 16.15 descartável (todas as
 * migrations, Hibernate em validate): snapshot na abertura, nenhuma comanda
 * existente recalculada, comandas anteriores ao snapshot congeladas no
 * percentual que já usavam, dispensa da taxa, arredondamento e isolamento.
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
class EstablishmentServiceFeeIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private EstablishmentServiceFeeService serviceFee;
    @Autowired private OrderService orderService;
    @Autowired private OrderPaymentService payments;
    @Autowired private OrderHistoryService history;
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

    // ---------------------------------------------------------------------
    // Consulta e alteração
    // ---------------------------------------------------------------------

    @Test
    void ownerChangesWaiterReadsAndEachEstablishmentKeepsItsOwn() {
        Shop a = shop("10.00");
        Shop b = shop("5.00");

        assertMoney(serviceFee.get(a.id(), a.waiter).serviceFeePercentage(), "10.00");
        assertMoney(serviceFee.update(a.id(), new BigDecimal("12.5"), a.owner).serviceFeePercentage(), "12.50");
        assertMoney(serviceFee.get(a.id(), a.waiter).serviceFeePercentage(), "12.50");

        assertThatThrownBy(() -> serviceFee.update(a.id(), new BigDecimal("30"), a.waiter))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> serviceFee.update(b.id(), new BigDecimal("30"), a.owner))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> serviceFee.get(b.id(), a.waiter))
                .isInstanceOf(ResponseStatusException.class);

        assertMoney(stored(a), "12.50");
        assertMoney(stored(b), "5.00");
    }

    // ---------------------------------------------------------------------
    // Aplicação aos pedidos
    // ---------------------------------------------------------------------

    @Test
    void newOrdersSnapshotTheConfiguredPercentageWithServerRounding() {
        Shop s = shop("10.00");
        serviceFee.update(s.id(), new BigDecimal("12.50"), s.owner);

        // 1 × 13,33 = 13,33; 12,5% = 1,66625 → 1,67 (HALF_UP); total 15,00.
        OrderModel order = s.open(s.odd, 1);
        OrderModel stored = orderRepository.findById(order.getId()).orElseThrow();
        assertThat(stored.isServiceFeePercentageFrozen()).isTrue();
        assertMoney(stored.getServiceFeePercentage(), "12.50");

        OrderFinancialSummaryResponse summary = payments.summary(order.getId(), s.owner, null);
        assertMoney(summary.subtotal(), "13.33");
        assertMoney(summary.serviceFeePercentage(), "12.50");
        assertMoney(summary.serviceFeeAmount(), "1.67");
        assertMoney(summary.total(), "15.00");
    }

    @Test
    void changingTheConfigurationNeverRecalculatesExistingOrdersOrPayments() {
        Shop s = shop("10.00");

        // Comanda fechada a 10%: 2 × 12,50 = 25,00 + 2,50 = 27,50.
        OrderModel closed = s.open(s.beer, 2);
        payments.registerCash(closed.getId(), new CashPaymentRequest(null, new BigDecimal("30.00"), null),
                s.waiter, null);
        orderService.closeByOrderId(closed.getId(), s.waiter, null);
        OrderModel closedBefore = orderRepository.findById(closed.getId()).orElseThrow();
        int paymentsBefore = paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(closed.getId()).size();

        // Comanda aberta a 10%, sem pagamento: o snapshot já está gravado.
        OrderModel open = s.openOnSecondTable(s.beer, 2);
        assertMoney(payments.summary(open.getId(), s.owner, null).total(), "27.50");

        serviceFee.update(s.id(), new BigDecimal("20"), s.owner);

        // Nada muda nas comandas existentes.
        OrderFinancialSummaryResponse openAfter = payments.summary(open.getId(), s.owner, null);
        assertMoney(openAfter.serviceFeePercentage(), "10.00");
        assertMoney(openAfter.total(), "27.50");

        OrderModel closedAfter = orderRepository.findById(closed.getId()).orElseThrow();
        assertMoney(closedAfter.getSubtotalAmount(), closedBefore.getSubtotalAmount().toPlainString());
        assertMoney(closedAfter.getServiceFeePercentage(), "10.00");
        assertMoney(closedAfter.getServiceFeeAmount(), "2.50");
        assertMoney(closedAfter.getTotalAmount(), "27.50");
        assertThat(closedAfter.getClosedAt()).isEqualTo(closedBefore.getClosedAt());
        assertThat(paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(closed.getId())).hasSize(paymentsBefore);

        // O histórico mostra os mesmos valores.
        var rows = history.history(s.owner, null, null, null, null, 0, 20).content();
        assertThat(rows).filteredOn(r -> r.orderId().equals(closed.getId()))
                .singleElement().satisfies(r -> assertMoney(r.totalAmount(), "27.50"));
        assertThat(rows).filteredOn(r -> r.orderId().equals(open.getId()))
                .singleElement().satisfies(r -> assertMoney(r.serviceFeePercentage(), "10.00"));

        // A próxima comanda usa 20%: 25,00 + 5,00 = 30,00.
        orderService.closeByOrderId(settle(s, open), s.waiter, null);
        OrderModel next = s.open(s.beer, 2);
        assertMoney(payments.summary(next.getId(), s.owner, null).serviceFeePercentage(), "20.00");
        assertMoney(payments.summary(next.getId(), s.owner, null).total(), "30.00");
    }

    @Test
    void openOrdersFromBeforeTheSnapshotAreFrozenAtThePercentageTheyWereUsing() {
        Shop s = shop("10.00");
        // Como o código anterior gravava: OPEN, sem snapshot (frozen = false).
        OrderModel legacyOpen = s.legacyOpenOrder(s.beer, 2);
        // E uma comanda fechada pelo fluxo anterior à T9 (sem pagamentos).
        OrderModel legacyClosed = s.legacyClosedOrder();

        assertMoney(payments.summary(legacyOpen.getId(), s.owner, null).total(), "27.50");
        assertThat(payments.summary(legacyClosed.getId(), s.owner, null).legacyUntracked()).isTrue();

        serviceFee.update(s.id(), new BigDecimal("20"), s.owner);

        OrderModel frozen = orderRepository.findById(legacyOpen.getId()).orElseThrow();
        assertThat(frozen.isServiceFeePercentageFrozen()).isTrue();
        assertMoney(frozen.getServiceFeePercentage(), "10.00");
        assertMoney(payments.summary(legacyOpen.getId(), s.owner, null).total(), "27.50");

        // A fechada não é tocada e continua reconhecida como anterior à T9.
        OrderModel closedAfter = orderRepository.findById(legacyClosed.getId()).orElseThrow();
        assertThat(closedAfter.isServiceFeePercentageFrozen()).isFalse();
        assertMoney(closedAfter.getTotalAmount(), "22.00");
        assertThat(payments.summary(legacyClosed.getId(), s.owner, null).legacyUntracked()).isTrue();
    }

    @Test
    void zeroPercentDisablesTheFeeForNewOrders() {
        Shop s = shop("10.00");
        serviceFee.update(s.id(), BigDecimal.ZERO, s.owner);

        OrderModel order = s.open(s.beer, 2);
        OrderFinancialSummaryResponse summary = payments.summary(order.getId(), s.owner, null);
        assertMoney(summary.serviceFeePercentage(), "0.00");
        assertMoney(summary.serviceFeeAmount(), "0.00");
        assertMoney(summary.total(), "25.00");
    }

    @Test
    void waiverStillZeroesTheFeeAndRestoringUsesTheOrdersSnapshot() {
        Shop s = shop("12.50");
        OrderModel order = s.open(s.beer, 2); // 25,00 + 3,13 (3,125 → 3,13) = 28,13

        assertMoney(payments.summary(order.getId(), s.owner, null).total(), "28.13");

        payments.setServiceFeeWaiver(order.getId(), true, s.owner, null);
        assertMoney(payments.summary(order.getId(), s.owner, null).serviceFeeAmount(), "0.00");
        assertMoney(payments.summary(order.getId(), s.owner, null).total(), "25.00");

        serviceFee.update(s.id(), new BigDecimal("20"), s.owner);

        payments.setServiceFeeWaiver(order.getId(), false, s.owner, null);
        OrderFinancialSummaryResponse restored = payments.summary(order.getId(), s.owner, null);
        assertMoney(restored.serviceFeePercentage(), "12.50");
        assertMoney(restored.total(), "28.13");
    }

    // ---------------------------------------------------------------------
    // Auxiliares
    // ---------------------------------------------------------------------

    /** Paga em dinheiro o saldo da comanda e devolve o id dela. */
    private UUID settle(Shop s, OrderModel order) {
        payments.registerCash(order.getId(), new CashPaymentRequest(null, new BigDecimal("100.00"), null),
                s.waiter, null);
        return order.getId();
    }

    private BigDecimal stored(Shop s) {
        return establishmentRepository.findById(s.id()).orElseThrow().getDefaultServiceFeePercentage();
    }

    private static void assertMoney(BigDecimal actual, String expected) {
        assertThat(actual).isEqualByComparingTo(expected);
        assertThat(actual.scale()).isEqualTo(2);
    }

    private Shop shop(String percentage) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Shop s = new Shop();

        Establishment e = new Establishment();
        e.setName("Bar " + suffix);
        e.setDefaultServiceFeePercentage(new BigDecimal(percentage));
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
        s.table3 = table(s.establishment, 3);
        s.card1 = card(s.establishment, "NFC-1-" + suffix);
        s.card2 = card(s.establishment, "NFC-2-" + suffix);
        s.beer = product(s.establishment, "Cerveja", "12.50");
        s.odd = product(s.establishment, "Dose", "13.33");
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
        TableModel table3;
        CardModel card1;
        CardModel card2;
        ProductModel beer;
        ProductModel odd;

        UUID id() {
            return establishment.getId();
        }

        /** Abre pelo fluxo real (cartão 1, mesa 1). */
        OrderModel open(ProductModel product, int quantity) {
            return orderService.addItemsToOrder(card1.getCardCode(), table1.getId(),
                    List.of(new PedidoDTO(product.getId(), quantity, null)), waiter, null);
        }

        /** Abre pelo fluxo real (cartão 2, mesa 2). */
        OrderModel openOnSecondTable(ProductModel product, int quantity) {
            return orderService.addItemsToOrder(card2.getCardCode(), table2.getId(),
                    List.of(new PedidoDTO(product.getId(), quantity, null)), waiter, null);
        }

        /** Comanda aberta como o código anterior gravava: sem snapshot da taxa. */
        OrderModel legacyOpenOrder(ProductModel product, int quantity) {
            OrderModel order = new OrderModel();
            order.setStatus(OrderStatusEnum.OPEN);
            order.setTable(table3);
            order.setEstablishment(establishment);
            order.setServiceFeePercentage(null);
            order = orderRepository.save(order);

            OrderItemsModel item = new OrderItemsModel();
            item.setOrder(order);
            item.setProduct(product);
            item.setQuantity(quantity);
            item.setUnitPrice(product.getPrice());
            itemsRepository.save(item);
            return order;
        }

        /** Comanda fechada pelo fluxo anterior à T9: valores gravados, sem pagamentos nem snapshot. */
        OrderModel legacyClosedOrder() {
            OrderModel order = new OrderModel();
            order.setStatus(OrderStatusEnum.CLOSED);
            order.setTable(table3);
            order.setEstablishment(establishment);
            order.setCreatedAt(LocalDateTime.now().minusDays(30));
            order.setClosedAt(LocalDateTime.now().minusDays(30).plusHours(1));
            order.setSubtotalAmount(new BigDecimal("20.00"));
            order.setServiceFeePercentage(new BigDecimal("10.00"));
            order.setServiceFeeAmount(new BigDecimal("2.00"));
            order.setTotalAmount(new BigDecimal("22.00"));
            return orderRepository.save(order);
        }
    }
}
