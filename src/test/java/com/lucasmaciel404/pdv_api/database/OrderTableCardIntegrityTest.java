package com.lucasmaciel404.pdv_api.database;

import com.lucasmaciel404.pdv_api.dto.PedidoDTO;
import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TableStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.CardModel;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.ProductModel;
import com.lucasmaciel404.pdv_api.model.TableModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.CardRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.repository.ProductRepository;
import com.lucasmaciel404.pdv_api.repository.TableRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.service.CardService;
import com.lucasmaciel404.pdv_api.service.OrderService;
import com.lucasmaciel404.pdv_api.service.TableService;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Regras de mesa, cartão e comanda com o serviço real, o schema criado pelas
 * migrações (V1 + V2) e ddl-auto=validate, em PostgreSQL 16.15 descartável.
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
class OrderTableCardIntegrityTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private OrderService orderService;
    @Autowired private com.lucasmaciel404.pdv_api.service.payment.OrderPaymentService paymentService;
    @Autowired private TableService tableService;
    @Autowired private CardService cardService;
    @Autowired private OrderRepository orderRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private EstablishmentRepository establishmentRepository;
    @Autowired private UserEstablishmentRepository userEstablishmentRepository;
    @Autowired private TableRepository tableRepository;
    @Autowired private CardRepository cardRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository subscriptionRepository;

    // ---------- abertura e ocupação ----------

    @Test
    void opensAnOrderOnAFreeTableAndOccupiesTableAndCard() {
        Fixture f = fixture();

        OrderModel order = f.addItems("NFC-1", f.table1);

        assertThat(order.getStatus()).isEqualTo(OrderStatusEnum.OPEN);
        assertThat(openOrderOf(f.table1)).isEqualTo(order.getId());
        assertThat(orderRepository.findFirstByCard_IdAndStatus(f.card1.getId(), OrderStatusEnum.OPEN))
                .map(OrderModel::getId).contains(order.getId());

        // Mesmo cartão na mesma mesa reaproveita a comanda aberta.
        OrderModel again = f.addItems("NFC-1", f.table1);
        assertThat(again.getId()).isEqualTo(order.getId());
    }

    @Test
    void rejectsASecondOrderOnTheSameTable() {
        Fixture f = fixture();
        f.addItems("NFC-1", f.table1);

        assertApiError(() -> f.addItems("NFC-2", f.table1), OrderService.CODE_TABLE_OCCUPIED);
        assertApiError(() -> orderService.createOrderByCardId(f.card2.getCardCode(), f.table1.getId(), f.ownerEmail, null),
                OrderService.CODE_TABLE_OCCUPIED);

        assertThat(orderRepository.findByTable_IdInAndStatus(List.of(f.table1.getId()), OrderStatusEnum.OPEN))
                .hasSize(1);
    }

    @Test
    void rejectsACardThatIsAlreadyInAnotherOpenOrder() {
        Fixture f = fixture();
        f.addItems("NFC-1", f.table1);

        assertApiError(() -> f.addItems("NFC-1", f.table2), OrderService.CODE_CARD_IN_USE);
        assertApiError(() -> orderService.createOrderByCardId(f.card1.getCardCode(), f.table2.getId(), f.ownerEmail, null),
                OrderService.CODE_CARD_IN_USE);

        assertThat(openOrderOf(f.table2)).isNull();
    }

    @Test
    void closingReleasesTableAndCardForReuse() {
        Fixture f = fixture();
        OrderModel first = f.addItems("NFC-1", f.table1);

        // Saldo zero antes de fechar (T9).
        paymentService.registerCash(first.getId(), new com.lucasmaciel404.pdv_api.dto.request.CashPaymentRequest(null, new BigDecimal("1000.00"), null), f.ownerEmail, null);
        orderService.closeByOrderId(first.getId(), f.ownerEmail, null);

        assertThat(openOrderOf(f.table1)).isNull();
        assertThat(orderRepository.existsByCard_IdAndStatus(f.card1.getId(), OrderStatusEnum.OPEN)).isFalse();

        // O cartão pode ir para outra mesa e a mesa pode receber outro cartão.
        OrderModel reusedCard = f.addItems("NFC-1", f.table2);
        OrderModel reusedTable = f.addItems("NFC-2", f.table1);

        assertThat(reusedCard.getId()).isNotEqualTo(first.getId());
        assertThat(reusedTable.getId()).isNotEqualTo(first.getId());

        // Fechar de novo o pedido já encerrado é recusado.
        assertThatThrownBy(() -> orderService.closeByOrderId(first.getId(), f.ownerEmail, null))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void occupiedTableAndCardInUseCannotBeDeactivated() {
        Fixture f = fixture();
        f.addItems("NFC-1", f.table1);

        assertApiError(() -> tableService.delete(f.table1.getId(), f.ownerEmail), OrderService.CODE_TABLE_OCCUPIED);
        assertApiError(() -> cardService.deleteCard(f.card1.getId(), f.ownerEmail, null), OrderService.CODE_CARD_IN_USE);

        assertThat(tableRepository.findById(f.table1.getId()).orElseThrow().getActive()).isTrue();
        assertThat(cardRepository.findById(f.card1.getId()).orElseThrow().getActive()).isTrue();
    }

    @Test
    void occupancyIsDerivedFromOpenOrders() {
        Fixture f = fixture();
        OrderModel order = f.addItems("NFC-1", f.table1);

        var openOrders = tableService.openOrdersByTable(List.of(f.table1, f.table2));
        var mapper = new com.lucasmaciel404.pdv_api.dto.mapper.TableMapper();

        var occupied = mapper.toResponse(f.table1, openOrders.get(f.table1.getId()));
        var free = mapper.toResponse(f.table2, openOrders.get(f.table2.getId()));

        assertThat(occupied.occupied()).isTrue();
        assertThat(occupied.status()).isEqualTo(TableStatusEnum.CLOSED);
        assertThat(occupied.cardId()).isEqualTo(f.card1.getId());
        assertThat(occupied.openOrderId()).isEqualTo(order.getId());

        assertThat(free.occupied()).isFalse();
        assertThat(free.status()).isEqualTo(TableStatusEnum.OPEN);
        assertThat(free.cardId()).isNull();
        assertThat(free.openOrderId()).isNull();
    }

    @Test
    void rejectsCardsAndTablesOfAnotherEstablishment() {
        Fixture a = fixture();
        Fixture b = fixture();

        // OWNER de A usando o cartão de B: o cartão não existe no contexto de A.
        assertThatThrownBy(() -> orderService.addItemsToOrder(
                b.card1.getCardCode(), a.table1.getId(), a.items(), a.ownerEmail, null))
                .isInstanceOf(EntityNotFoundException.class);

        // OWNER de A usando a mesa de B.
        assertThatThrownBy(() -> orderService.addItemsToOrder(
                a.card1.getCardCode(), b.table1.getId(), a.items(), a.ownerEmail, null))
                .isInstanceOf(EntityNotFoundException.class);

        assertThat(openOrderOf(a.table1)).isNull();
        assertThat(openOrderOf(b.table1)).isNull();
    }

    @Test
    void cardCodeIsUniquePerEstablishmentNotGlobally() {
        Fixture a = fixture();
        Fixture b = fixture();
        String shared = "NFC-SHARED-" + UUID.randomUUID().toString().substring(0, 8);

        // O mesmo cartão físico pode ser cadastrado em dois estabelecimentos (V11).
        CardModel inA = card(a.card1.getEstablishment(), shared, false);
        CardModel inB = card(b.card1.getEstablishment(), shared, false);
        assertThat(inA.getId()).isNotEqualTo(inB.getId());

        // Cada estabelecimento enxerga só o próprio.
        assertThat(cardRepository.findByCardCodeAndEstablishmentId(shared, a.card1.getEstablishment().getId()))
                .map(CardModel::getId).contains(inA.getId());
        assertThat(cardRepository.findByCardCodeAndEstablishmentId(shared, b.card1.getEstablishment().getId()))
                .map(CardModel::getId).contains(inB.getId());

        // Dentro do mesmo estabelecimento o banco recusa o código repetido.
        assertThatThrownBy(() -> card(a.card1.getEstablishment(), shared, false))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    // ---------- concorrência ----------

    @Test
    void concurrentOpeningsOnTheSameTableAllowExactlyOne() throws Exception {
        for (int round = 0; round < 5; round++) {
            Fixture f = fixture();

            List<Outcome> outcomes = runConcurrently(
                    () -> f.addItems("NFC-1", f.table1),
                    () -> f.addItems("NFC-2", f.table1)
            );

            assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
            assertThat(outcomes).filteredOn(o -> !o.succeeded())
                    .singleElement()
                    .satisfies(o -> assertThat(o.code()).isEqualTo(OrderService.CODE_TABLE_OCCUPIED));
            assertThat(orderRepository.findByTable_IdInAndStatus(List.of(f.table1.getId()), OrderStatusEnum.OPEN))
                    .hasSize(1);
        }
    }

    @Test
    void concurrentOpeningsWithTheSameCardAllowExactlyOne() throws Exception {
        for (int round = 0; round < 5; round++) {
            Fixture f = fixture();

            List<Outcome> outcomes = runConcurrently(
                    () -> f.addItems("NFC-1", f.table1),
                    () -> f.addItems("NFC-1", f.table2)
            );

            assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
            assertThat(outcomes).filteredOn(o -> !o.succeeded())
                    .singleElement()
                    .satisfies(o -> assertThat(o.code()).isEqualTo(OrderService.CODE_CARD_IN_USE));
            assertThat(orderRepository.findFirstByCard_IdAndStatus(f.card1.getId(), OrderStatusEnum.OPEN))
                    .isPresent();
        }
    }

    // ---------- helpers ----------

    record Outcome(boolean succeeded, String code) {}

    private List<Outcome> runConcurrently(Callable<?> first, Callable<?> second) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (Callable<?> task : List.of(first, second)) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();

            List<Outcome> outcomes = new ArrayList<>();
            for (Future<?> future : futures) {
                try {
                    future.get(30, TimeUnit.SECONDS);
                    outcomes.add(new Outcome(true, null));
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof ApiException api) {
                        outcomes.add(new Outcome(false, api.getCode()));
                    } else {
                        throw e;
                    }
                }
            }
            return outcomes;
        } finally {
            executor.shutdownNow();
        }
    }

    private UUID openOrderOf(TableModel table) {
        OrderModel order = orderRepository.findByTable_IdAndStatus(table.getId(), OrderStatusEnum.OPEN);
        return order == null ? null : order.getId();
    }

    private static void assertApiError(Runnable call, String code) {
        assertThatThrownBy(call::run)
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getCode()).isEqualTo(code));
    }

    /** Estabelecimento isolado por teste, com OWNER, 2 mesas, 2 cartões e 1 produto. */
    private Fixture fixture() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);

        Establishment establishment = new Establishment();
        establishment.setName("Bar " + suffix);
        establishment.setDefaultServiceFeePercentage(BigDecimal.TEN);
        establishment = establishmentRepository.save(establishment);

        // Assinatura ativa: este teste verifica mesa, cartão e comanda.
        com.lucasmaciel404.pdv_api.model.EstablishmentSubscription subscription =
                new com.lucasmaciel404.pdv_api.model.EstablishmentSubscription();
        subscription.setEstablishment(establishment);
        subscription.setStripeSubscriptionId("sub_" + suffix);
        subscription.setStripeStatus("active");
        subscription.setStatusEventAt(java.time.Instant.now());
        subscription.setUpdatedAt(java.time.Instant.now());
        subscriptionRepository.save(subscription);

        UserModel owner = new UserModel();
        owner.setName("Owner " + suffix);
        owner.setEmail("owner-" + suffix + "@test.com");
        owner.setPassword("not-used");
        owner.setRole(UserRoleEnum.USER);
        owner = userRepository.save(owner);

        UserEstablishment link = new UserEstablishment();
        link.setUser(owner);
        link.setEstablishment(establishment);
        link.setRole(UserRoleEnum.OWNER);
        userEstablishmentRepository.save(link);

        Fixture f = new Fixture();
        f.ownerEmail = owner.getEmail();
        f.table1 = table(establishment, 1);
        f.table2 = table(establishment, 2);
        f.card1 = card(establishment, "NFC-1");
        f.card2 = card(establishment, "NFC-2");

        ProductModel product = new ProductModel();
        product.setName("Cerveja");
        product.setPrice(new BigDecimal("12.50"));
        product.setEstablishment(establishment);
        f.product = productRepository.save(product);
        return f;
    }

    private TableModel table(Establishment establishment, int number) {
        TableModel table = new TableModel();
        table.setNumber(number);
        table.setStatus(TableStatusEnum.OPEN);
        table.setEstablishment(establishment);
        return tableRepository.save(table);
    }

    private CardModel card(Establishment establishment, String code) {
        return card(establishment, code, true);
    }

    private CardModel card(Establishment establishment, String code, boolean suffixed) {
        if (!suffixed) {
            CardModel card = new CardModel();
            card.setCardCode(code);
            card.setEstablishment(establishment);
            return cardRepository.saveAndFlush(card);
        }
        CardModel card = new CardModel();
        // Código distinto por fixture: o teste de outro estabelecimento precisa
        // que o código de B não exista em A.
        card.setCardCode(code + "-" + establishment.getId().toString().substring(0, 8));
        card.setEstablishment(establishment);
        return cardRepository.save(card);
    }

    class Fixture {
        String ownerEmail;
        TableModel table1;
        TableModel table2;
        CardModel card1;
        CardModel card2;
        ProductModel product;

        List<PedidoDTO> items() {
            return List.of(new PedidoDTO(product.getId(), 1, null));
        }

        /** "NFC-1"/"NFC-2" referem-se aos cartões desta fixture. */
        OrderModel addItems(String logicalCode, TableModel table) {
            String code = "NFC-1".equals(logicalCode) ? card1.getCardCode() : card2.getCardCode();
            return orderService.addItemsToOrder(code, table.getId(), items(), ownerEmail, null);
        }
    }
}
