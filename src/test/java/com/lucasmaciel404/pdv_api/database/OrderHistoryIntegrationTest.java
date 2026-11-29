package com.lucasmaciel404.pdv_api.database;

import com.lucasmaciel404.pdv_api.dto.PedidoDTO;
import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TableStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.request.CashPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.response.OrderFinancialSummaryResponse;
import com.lucasmaciel404.pdv_api.dto.response.OrderHistoryItemResponse;
import com.lucasmaciel404.pdv_api.dto.response.OrderHistoryPageResponse;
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
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.repository.ProductRepository;
import com.lucasmaciel404.pdv_api.repository.TableRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.service.OrderHistoryService;
import com.lucasmaciel404.pdv_api.service.OrderService;
import com.lucasmaciel404.pdv_api.service.payment.OrderPaymentService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Histórico de pedidos em PostgreSQL 16.15 descartável (todas as migrations,
 * Hibernate em validate): filtros, paginação e ordenação no banco, isolamento
 * entre estabelecimentos, valores iguais aos do resumo financeiro e número de
 * consultas independente do tamanho da página (sem N+1).
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "jwt.secret=test-secret-with-at-least-256-bits-0123456789abcdef",
        "jwt.expiration=3600000",
        "stripe.secret-key=sk_test_dummy",
        "stripe.webhook-secret=whsec_dummy",
        "resend.api.key=re_dummy",
        "documents.encryption.keys=v1:MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "documents.encryption.active-key=v1"
})
@Testcontainers(disabledWithoutDocker = true)
class OrderHistoryIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private OrderHistoryService history;
    @Autowired private OrderService orderService;
    @Autowired private OrderPaymentService payments;
    @Autowired private OrderRepository orderRepository;
    @Autowired private EstablishmentRepository establishmentRepository;
    @Autowired private EstablishmentSubscriptionRepository subscriptionRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserEstablishmentRepository linkRepository;
    @Autowired private TableRepository tableRepository;
    @Autowired private CardRepository cardRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private EntityManagerFactory entityManagerFactory;

    private static final LocalDateTime BASE = LocalDateTime.of(2026, 11, 10, 12, 0);

    // ---------------------------------------------------------------------
    // Filtros
    // ---------------------------------------------------------------------

    @Test
    void periodIsInclusiveByCreationDateOnTheServerClock() {
        Shop s = shop();
        OrderModel lastSecond = s.closed(LocalDateTime.of(2026, 11, 10, 23, 59, 59));
        OrderModel firstSecond = s.closed(LocalDateTime.of(2026, 11, 9, 0, 0, 0));
        s.closed(LocalDateTime.of(2026, 11, 11, 0, 0, 0));
        s.closed(LocalDateTime.of(2026, 11, 8, 23, 59, 59));

        OrderHistoryPageResponse page = history.history(s.owner, null,
                LocalDate.of(2026, 11, 9), LocalDate.of(2026, 11, 10), null, 0, 20);

        assertThat(ids(page)).containsExactly(lastSecond.getId(), firstSecond.getId());
        assertThat(page.totalElements()).isEqualTo(2);

        // Só a data inicial ou só a final.
        assertThat(history.history(s.owner, null, LocalDate.of(2026, 11, 11), null, null, 0, 20)
                .totalElements()).isEqualTo(1);
        assertThat(history.history(s.owner, null, null, LocalDate.of(2026, 11, 8), null, 0, 20)
                .totalElements()).isEqualTo(1);
    }

    @Test
    void statusFilterAcceptsOneOrSeveralStatuses() {
        Shop s = shop();
        OrderModel open = s.open();
        OrderModel closed = s.closed(BASE);
        OrderModel canceled = s.order(OrderStatusEnum.CANCELED, BASE.minusDays(1));

        assertThat(ids(history.history(s.owner, null, null, null, List.of(OrderStatusEnum.OPEN), 0, 20)))
                .containsExactly(open.getId());
        assertThat(ids(history.history(s.owner, null, null, null,
                List.of(OrderStatusEnum.CLOSED, OrderStatusEnum.CANCELED), 0, 20)))
                .containsExactly(closed.getId(), canceled.getId());
        assertThat(history.history(s.owner, null, null, null, null, 0, 20).totalElements()).isEqualTo(3);
    }

    @Test
    void emptyResultsReturnAnEmptyPage() {
        Shop s = shop();

        OrderHistoryPageResponse none = history.history(s.waiter, null, null, null, null, 0, 20);
        assertThat(none.content()).isEmpty();
        assertThat(none.totalElements()).isZero();
        assertThat(none.totalPages()).isZero();
        assertThat(none.hasNext()).isFalse();

        s.closed(BASE);
        OrderHistoryPageResponse outOfRange = history.history(s.waiter, null,
                LocalDate.of(2020, 1, 1), LocalDate.of(2020, 1, 31), null, 0, 20);
        assertThat(outOfRange.content()).isEmpty();

        // Página além do fim: vazia, com o total real.
        OrderHistoryPageResponse beyond = history.history(s.waiter, null, null, null, null, 5, 20);
        assertThat(beyond.content()).isEmpty();
        assertThat(beyond.totalElements()).isEqualTo(1);
    }

    // ---------------------------------------------------------------------
    // Paginação e ordenação
    // ---------------------------------------------------------------------

    @Test
    void pagesAreDisjointNewestFirstWithStableTieBreak() {
        Shop s = shop();
        List<UUID> created = new ArrayList<>();
        for (int i = 0; i < 23; i++) {
            created.add(s.closed(BASE.plusMinutes(i)).getId());
        }
        // Mesmo createdAt: o desempate por id mantém a ordem estável entre páginas.
        for (int i = 0; i < 2; i++) {
            created.add(s.closed(BASE.minusDays(1)).getId());
        }

        List<UUID> seen = new ArrayList<>();
        List<LocalDateTime> dates = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            OrderHistoryPageResponse result = history.history(s.owner, null, null, null, null, page, 10);
            assertThat(result.totalElements()).isEqualTo(25);
            assertThat(result.totalPages()).isEqualTo(3);
            assertThat(result.hasNext()).isEqualTo(page < 2);
            assertThat(result.content()).hasSize(page < 2 ? 10 : 5);
            result.content().forEach(item -> {
                seen.add(item.orderId());
                dates.add(item.createdAt());
            });
        }

        assertThat(seen).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(created);
        assertThat(dates).isSortedAccordingTo((a, b) -> b.compareTo(a));
        assertThat(seen.getFirst()).isEqualTo(created.get(22));

        // Os dois empatados ficam no fim, e repetir a consulta devolve a mesma ordem
        // (desempate por id no banco; a ordem do uuid no PostgreSQL não é a do Java).
        assertThat(seen.subList(23, 25)).containsExactlyInAnyOrderElementsOf(created.subList(23, 25));
        for (int repeat = 0; repeat < 3; repeat++) {
            assertThat(ids(history.history(s.owner, null, null, null, null, 2, 10)))
                    .isEqualTo(seen.subList(20, 25));
        }
    }

    // ---------------------------------------------------------------------
    // Isolamento e permissões
    // ---------------------------------------------------------------------

    @Test
    void eachEstablishmentSeesOnlyItsOwnOrders() {
        Shop a = shop();
        Shop b = shop();
        OrderModel orderA = a.closed(BASE);
        OrderModel orderB = b.closed(BASE);

        assertThat(ids(history.history(a.owner, null, null, null, null, 0, 20))).containsExactly(orderA.getId());
        assertThat(ids(history.history(b.waiter, null, null, null, null, 0, 20))).containsExactly(orderB.getId());

        // Trocar o id do estabelecimento no header não dá acesso.
        assertThatThrownBy(() -> history.history(a.owner, b.establishment.getId().toString(),
                null, null, null, 0, 20))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo("MEMBERSHIP_REQUIRED"));
        assertThatThrownBy(() -> history.history(a.waiter, b.establishment.getId().toString(),
                null, null, null, 0, 20))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo("MEMBERSHIP_REQUIRED"));
    }

    @Test
    void invalidRangesAreRejectedBeforeQuerying() {
        Shop s = shop();
        assertThatThrownBy(() -> history.history(s.owner, null,
                LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 1), null, 0, 20))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(OrderHistoryService.CODE_INVALID_DATE_RANGE));
        assertThatThrownBy(() -> history.history(s.owner, null, null, null, null, 0, 101))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(OrderHistoryService.CODE_INVALID_PAGINATION));
    }

    // ---------------------------------------------------------------------
    // Valores e consultas
    // ---------------------------------------------------------------------

    @Test
    void valuesMatchTheFinancialSummaryForOpenAndClosedOrders() {
        Shop s = shop();
        OrderModel open = s.open();
        payments.registerCash(open.getId(), new CashPaymentRequest(new BigDecimal("10.00"),
                new BigDecimal("20.00"), null), s.waiter, null);

        OrderModel paidAndClosed = s.openSecond();
        payments.registerCash(paidAndClosed.getId(), new CashPaymentRequest(null,
                new BigDecimal("100.00"), null), s.waiter, null);
        orderService.closeByOrderId(paidAndClosed.getId(), s.owner, null);

        OrderModel legacy = s.closed(BASE);

        List<OrderHistoryItemResponse> rows = history.history(s.owner, null, null, null, null, 0, 20).content();

        for (OrderModel order : List.of(open, paidAndClosed, legacy)) {
            OrderHistoryItemResponse row = rows.stream()
                    .filter(r -> r.orderId().equals(order.getId())).findFirst().orElseThrow();
            OrderFinancialSummaryResponse summary = payments.summary(order.getId(), s.owner, null);

            assertThat(row.status()).isEqualTo(summary.status());
            assertThat(row.subtotalAmount()).isEqualByComparingTo(summary.subtotal());
            assertThat(row.serviceFeePercentage()).isEqualByComparingTo(summary.serviceFeePercentage());
            assertThat(row.serviceFeeAmount()).isEqualByComparingTo(summary.serviceFeeAmount());
            assertThat(row.totalAmount()).isEqualByComparingTo(summary.total());
            assertThat(row.paidAmount()).isEqualByComparingTo(summary.paidAmount());
            assertThat(row.pendingAmount()).isEqualByComparingTo(summary.pendingAmount());
            assertThat(row.balanceDue()).isEqualByComparingTo(summary.balanceDue());
            assertThat(row.legacyUntracked()).isEqualTo(summary.legacyUntracked());
        }

        OrderHistoryItemResponse openRow = rows.stream()
                .filter(r -> r.orderId().equals(open.getId())).findFirst().orElseThrow();
        assertThat(openRow.tableNumber()).isEqualTo(1);
        assertThat(openRow.cardCode()).isEqualTo(s.card1.getCardCode());
        assertThat(openRow.totalAmount()).isEqualByComparingTo("27.50");
        assertThat(openRow.paidAmount()).isEqualByComparingTo("10.00");
        assertThat(openRow.balanceDue()).isEqualByComparingTo("17.50");

        OrderHistoryItemResponse closedRow = rows.stream()
                .filter(r -> r.orderId().equals(paidAndClosed.getId())).findFirst().orElseThrow();
        assertThat(closedRow.closedAt()).isNotNull();
        assertThat(closedRow.balanceDue()).isEqualByComparingTo("0.00");
    }

    @Test
    void numberOfQueriesDoesNotGrowWithThePageSize() {
        Shop s = shop();
        s.open();
        s.openSecond();
        for (int i = 0; i < 20; i++) {
            s.closed(BASE.minusHours(i));
        }

        long small = statements(() -> history.history(s.owner, null, null, null, null, 0, 2));
        long large = statements(() -> history.history(s.owner, null, null, null, null, 0, 22));

        assertThat(large).isEqualTo(small);
        // Fixo por requisição: usuário, vínculos e o estabelecimento do vínculo
        // (UserEstablishment.establishment é EAGER, no resolvedor de contexto
        // compartilhado por /order/**); página, contagem, itens, pagamentos e estornos (V13).
        assertThat(large).isLessThanOrEqualTo(8);
    }

    // ---------------------------------------------------------------------
    // Auxiliares
    // ---------------------------------------------------------------------

    private long statements(Runnable call) {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        call.run();
        return statistics.getPrepareStatementCount();
    }

    private static List<UUID> ids(OrderHistoryPageResponse page) {
        return page.content().stream().map(OrderHistoryItemResponse::orderId).toList();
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
        s.table3 = table(s.establishment, 3);
        s.card1 = card(s.establishment, "NFC-1-" + suffix);
        s.card2 = card(s.establishment, "NFC-2-" + suffix);
        s.beer = product(s.establishment, "Cerveja", "12.50");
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

        /** Comanda aberta pelo fluxo real: 2 cervejas na mesa 1 (R$ 27,50 com taxa). */
        OrderModel open() {
            return orderService.addItemsToOrder(card1.getCardCode(), table1.getId(),
                    List.of(new PedidoDTO(beer.getId(), 2, null)), waiter, null);
        }

        /** Comanda aberta pelo fluxo real: 1 cerveja na mesa 2 (R$ 13,75 com taxa). */
        OrderModel openSecond() {
            return orderService.addItemsToOrder(card2.getCardCode(), table2.getId(),
                    List.of(new PedidoDTO(beer.getId(), 1, null)), waiter, null);
        }

        /** Comanda encerrada antes do módulo de pagamentos (valores gravados, sem cartão). */
        OrderModel closed(LocalDateTime createdAt) {
            OrderModel order = order(OrderStatusEnum.CLOSED, createdAt);
            order.setClosedAt(createdAt.plusHours(1));
            order.setSubtotalAmount(new BigDecimal("20.00"));
            order.setServiceFeePercentage(new BigDecimal("10.00"));
            order.setServiceFeeAmount(new BigDecimal("2.00"));
            order.setTotalAmount(new BigDecimal("22.00"));
            return orderRepository.save(order);
        }

        OrderModel order(OrderStatusEnum status, LocalDateTime createdAt) {
            OrderModel order = new OrderModel();
            order.setStatus(status);
            order.setTable(table3);
            order.setEstablishment(establishment);
            order.setCreatedAt(createdAt);
            if (status == OrderStatusEnum.CANCELED) {
                // V12: comanda cancelada sempre registra quando e quem cancelou.
                order.setCanceledAt(java.time.Instant.now());
                order.setCanceledBy(userRepository.findByEmail(owner).orElseThrow());
            }
            return orderRepository.save(order);
        }
    }
}
