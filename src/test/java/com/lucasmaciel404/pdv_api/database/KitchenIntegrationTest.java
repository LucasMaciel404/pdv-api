package com.lucasmaciel404.pdv_api.database;

import com.lucasmaciel404.pdv_api.dto.PedidoDTO;
import com.lucasmaciel404.pdv_api.dto.enums.model.KitchenTicketStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.NotificationTypeEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TableStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.response.KitchenResponse;
import com.lucasmaciel404.pdv_api.dto.response.KitchenTicketPageResponse;
import com.lucasmaciel404.pdv_api.dto.response.KitchenTicketResponse;
import com.lucasmaciel404.pdv_api.dto.response.NotificationPageResponse;
import com.lucasmaciel404.pdv_api.dto.response.NotificationResponse;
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
import com.lucasmaciel404.pdv_api.repository.KitchenTicketRepository;
import com.lucasmaciel404.pdv_api.repository.NotificationRepository;
import com.lucasmaciel404.pdv_api.repository.ProductRepository;
import com.lucasmaciel404.pdv_api.repository.TableRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.service.EstablishmentMemberService;
import com.lucasmaciel404.pdv_api.service.OrderHistoryService;
import com.lucasmaciel404.pdv_api.service.OrderService;
import com.lucasmaciel404.pdv_api.service.ProductService;
import com.lucasmaciel404.pdv_api.service.TableService;
import com.lucasmaciel404.pdv_api.service.DashboardService;
import com.lucasmaciel404.pdv_api.service.kitchen.KitchenService;
import com.lucasmaciel404.pdv_api.service.kitchen.KitchenTicketService;
import com.lucasmaciel404.pdv_api.service.notification.NotificationService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Sort;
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
 * Cozinha, tickets e notificações em PostgreSQL 16.15 descartável (todas as
 * migrations até a V15, Hibernate em validate), pelos serviços reais.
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
class KitchenIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private KitchenService kitchens;
    @Autowired private KitchenTicketService tickets;
    @Autowired private NotificationService notifications;
    @Autowired private OrderService orderService;
    @Autowired private OrderHistoryService orderHistory;
    @Autowired private ProductService productService;
    @Autowired private TableService tableService;
    @Autowired private DashboardService dashboardService;
    @Autowired private EstablishmentMemberService members;
    @Autowired private KitchenTicketRepository ticketRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private EstablishmentRepository establishmentRepository;
    @Autowired private EstablishmentSubscriptionRepository subscriptionRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserEstablishmentRepository linkRepository;
    @Autowired private TableRepository tableRepository;
    @Autowired private CardRepository cardRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private JdbcTemplate jdbc;

    // ---------------------------------------------------------------------
    // Uma cozinha por estabelecimento
    // ---------------------------------------------------------------------

    @Test
    void ownerCreatesTheKitchenOnceAndEveryRoleCanReadIt() {
        Shop s = shop(false);

        KitchenResponse created = kitchens.create(s.establishment.getId(), "  Cozinha principal ", s.owner);

        assertThat(created.name()).isEqualTo("Cozinha principal");
        assertThat(created.establishmentId()).isEqualTo(s.establishment.getId());
        assertThat(kitchens.get(s.establishment.getId(), s.waiter1).id()).isEqualTo(created.id());
        assertThat(kitchens.get(s.establishment.getId(), s.cook).id()).isEqualTo(created.id());

        assertThatThrownBy(() -> kitchens.create(s.establishment.getId(), "Outra", s.owner))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo(KitchenService.CODE_KITCHEN_ALREADY_EXISTS);
                });
        assertThat(countKitchens(s.establishment.getId())).isEqualTo(1);
    }

    @Test
    void withoutNameTheKitchenIsCalledCozinha() {
        Shop s = shop(false);
        assertThat(kitchens.create(s.establishment.getId(), null, s.owner).name()).isEqualTo("Cozinha");
    }

    @Test
    void onlyOwnerCreatesTheKitchen() {
        Shop s = shop(false);

        assertThatThrownBy(() -> kitchens.create(s.establishment.getId(), null, s.waiter1))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("proprietário");
        assertThatThrownBy(() -> kitchens.create(s.establishment.getId(), null, s.cook))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(countKitchens(s.establishment.getId())).isZero();
    }

    @Test
    void readingAMissingKitchenAnswers404AndTheShopKeepsWorkingWithoutTickets() {
        Shop s = shop(false);

        assertThatThrownBy(() -> kitchens.get(s.establishment.getId(), s.owner))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(KitchenService.CODE_KITCHEN_NOT_FOUND));

        OrderModel order = s.send(s.waiter1, s.card1, s.table1, item(s.burger, 2));

        assertThat(order.getStatus().name()).isEqualTo("OPEN");
        assertThat(ticketRepository.countByOrder_Id(order.getId())).isZero();
    }

    @Test
    void concurrentCreationsLeaveExactlyOneKitchen() throws Exception {
        Shop s = shop(false);
        List<Callable<Boolean>> calls = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            calls.add(() -> {
                try {
                    kitchens.create(s.establishment.getId(), null, s.owner);
                    return true;
                } catch (ApiException e) {
                    assertThat(e.getCode()).isEqualTo(KitchenService.CODE_KITCHEN_ALREADY_EXISTS);
                    return false;
                }
            });
        }

        long created = runTogether(calls).stream().filter(Boolean::booleanValue).count();

        assertThat(created).isEqualTo(1);
        assertThat(countKitchens(s.establishment.getId())).isEqualTo(1);
    }

    // ---------------------------------------------------------------------
    // Tickets: um por envio, snapshot, ordem
    // ---------------------------------------------------------------------

    @Test
    void eachSendCreatesItsOwnTicketWithoutRepeatingEarlierItems() {
        Shop s = shop(true);

        s.send(s.waiter1, s.card1, s.table1, item(s.burger, 2), item(s.soda, 1));
        s.send(s.waiter1, s.card1, s.table1, item(s.fries, 1));

        List<KitchenTicketResponse> queue = s.queue(s.cook).content();
        assertThat(queue).hasSize(2);

        KitchenTicketResponse first = queue.get(0);
        assertThat(first.ticketNumber()).isEqualTo(1);
        assertThat(first.tableNumber()).isEqualTo(4);
        assertThat(first.cardCode()).isEqualTo(s.card1.getCardCode());
        assertThat(first.sentByName()).isEqualTo(s.waiter1Name);
        assertThat(first.sentByUserId()).isEqualTo(userId(s.waiter1));
        assertThat(first.status()).isEqualTo(KitchenTicketStatusEnum.RECEIVED);
        assertThat(first.items()).extracting(KitchenTicketResponse.Item::productName, KitchenTicketResponse.Item::quantity)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("Hambúrguer", 2),
                        org.assertj.core.groups.Tuple.tuple("Refrigerante", 1));

        KitchenTicketResponse second = queue.get(1);
        assertThat(second.ticketNumber()).isEqualTo(2);
        assertThat(second.orderId()).isEqualTo(first.orderId());
        assertThat(second.items()).extracting(KitchenTicketResponse.Item::productName, KitchenTicketResponse.Item::quantity)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Batata", 1));
    }

    @Test
    void notesAreKeptPerItemAndRepeatedItemsOfTheSameSendAreMerged() {
        Shop s = shop(true);

        s.send(s.waiter1, s.card1, s.table1,
                new PedidoDTO(s.burger.getId(), 1, null, "  sem cebola "),
                new PedidoDTO(s.burger.getId(), 2, null, "sem cebola"),
                new PedidoDTO(s.burger.getId(), 1, null, "   "),
                new PedidoDTO(s.soda.getId(), 1, null));

        KitchenTicketResponse ticket = s.queue(s.cook).content().getFirst();
        assertThat(ticket.items())
                .extracting(KitchenTicketResponse.Item::productName, KitchenTicketResponse.Item::quantity,
                        KitchenTicketResponse.Item::notes)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("Hambúrguer", 3, "sem cebola"),
                        org.assertj.core.groups.Tuple.tuple("Hambúrguer", 1, null),
                        org.assertj.core.groups.Tuple.tuple("Refrigerante", 1, null));
    }

    @Test
    void notesLongerThan255CharactersAreRejectedWithoutCreatingAnything() {
        Shop s = shop(true);

        assertThatThrownBy(() -> s.send(s.waiter1, s.card1, s.table1,
                new PedidoDTO(s.burger.getId(), 1, null, "x".repeat(256))))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(400));

        assertThat(s.queue(s.cook).content()).isEmpty();
    }

    @Test
    void theTicketKeepsTheSnapshotAfterTheProductChanges() {
        Shop s = shop(true);
        s.send(s.waiter1, s.card1, s.table1, item(s.burger, 1));

        ProductModel burger = productRepository.findById(s.burger.getId()).orElseThrow();
        burger.setName("X-Burger renomeado");
        burger.setActive(false);
        productRepository.save(burger);

        assertThat(s.queue(s.cook).content().getFirst().items().getFirst().productName()).isEqualTo("Hambúrguer");
    }

    @Test
    void eachTicketKeepsWhoSentIt() {
        Shop s = shop(true);
        s.send(s.waiter1, s.card1, s.table1, item(s.burger, 1));
        s.send(s.waiter2, s.card1, s.table1, item(s.soda, 1));

        List<KitchenTicketResponse> queue = s.queue(s.cook).content();
        assertThat(queue).extracting(KitchenTicketResponse::sentByName).containsExactly(s.waiter1Name, s.waiter2Name);
    }

    @Test
    void ownerAlsoSendsAndIsRecordedAsSender() {
        Shop s = shop(true);
        s.send(s.owner, s.card1, s.table1, item(s.burger, 1));

        assertThat(s.queue(s.owner).content().getFirst().sentByUserId()).isEqualTo(userId(s.owner));
    }

    @Test
    void aFailedSendCreatesNoTicket() {
        Shop s = shop(true);
        ProductModel inactive = product(s.establishment, "Inativo", "5.00");
        inactive.setActive(false);
        productRepository.save(inactive);

        assertThatThrownBy(() -> s.send(s.waiter1, s.card1, s.table1, item(s.burger, 1), item(inactive, 1)))
                .isInstanceOf(ApiException.class);

        assertThat(s.queue(s.cook).content()).isEmpty();
        assertThat(jdbc.queryForObject("select next_ticket_number from kitchens where establishment_id = ?",
                Long.class, s.establishment.getId())).isEqualTo(1L);
    }

    @Test
    void concurrentSendsGetDistinctSequentialNumbers() throws Exception {
        Shop s = shop(true);
        List<TableModel> tables = new ArrayList<>();
        List<CardModel> cards = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tables.add(table(s.establishment, 100 + i));
            cards.add(card(s.establishment, "C" + i + "-" + UUID.randomUUID().toString().substring(0, 6)));
        }

        List<Callable<Boolean>> calls = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            int index = i;
            calls.add(() -> {
                s.send(s.waiter1, cards.get(index), tables.get(index), item(s.burger, 1));
                return true;
            });
        }
        runTogether(calls);

        List<KitchenTicketResponse> queue = s.queue(s.cook).content();
        assertThat(queue).extracting(KitchenTicketResponse::ticketNumber)
                .containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L);
        // A ordem por número acompanha a ordem de chegada (sentAt não decresce).
        for (int i = 1; i < queue.size(); i++) {
            assertThat(queue.get(i).sentAt()).isAfterOrEqualTo(queue.get(i - 1).sentAt());
        }
    }

    @Test
    void queueFiltersByStatusAndSortsBothWays() {
        Shop s = shop(true);
        s.send(s.waiter1, s.card1, s.table1, item(s.burger, 1));
        s.send(s.waiter1, s.card1, s.table1, item(s.soda, 1));
        s.send(s.waiter1, s.card1, s.table1, item(s.fries, 1));
        List<KitchenTicketResponse> all = s.queue(s.cook).content();
        tickets.changeStatus(s.establishment.getId(), all.get(1).id(), KitchenTicketStatusEnum.READY, s.cook);

        assertThat(s.queue(s.cook).content()).extracting(KitchenTicketResponse::ticketNumber).containsExactly(1L, 3L);

        KitchenTicketPageResponse done = tickets.queue(s.establishment.getId(),
                List.of(KitchenTicketStatusEnum.READY), 0, 50, Sort.Direction.DESC, s.cook);
        assertThat(done.content()).extracting(KitchenTicketResponse::ticketNumber).containsExactly(2L);

        KitchenTicketPageResponse everything = tickets.queue(s.establishment.getId(),
                List.of(KitchenTicketStatusEnum.values()), 0, 2, Sort.Direction.DESC, s.cook);
        assertThat(everything.content()).extracting(KitchenTicketResponse::ticketNumber).containsExactly(3L, 2L);
        assertThat(everything.totalElements()).isEqualTo(3);
        assertThat(everything.hasNext()).isTrue();
    }

    @Test
    void queueRejectsInvalidPagination() {
        Shop s = shop(true);
        assertThatThrownBy(() -> tickets.queue(s.establishment.getId(), null, -1, 10, null, s.cook))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(400));
        assertThatThrownBy(() -> tickets.queue(s.establishment.getId(), null, 0, 101, null, s.cook))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(400));
    }

    @Test
    void theQueueRunsAFixedNumberOfQueriesWhateverTheNumberOfTickets() {
        Shop s = shop(true);
        s.send(s.waiter1, s.card1, s.table1, item(s.burger, 1), item(s.soda, 2));
        long small = statementsFor(() -> s.queue(s.cook));

        for (int i = 0; i < 15; i++) {
            s.send(s.waiter1, s.card1, s.table1, item(s.burger, 1), item(s.soda, 1), item(s.fries, 1));
        }
        Statistics statistics = statistics();
        statistics.clear();
        KitchenTicketPageResponse big = s.queue(s.cook);
        long large = statistics.getPrepareStatementCount();

        assertThat(big.content()).hasSize(16);
        assertThat(big.content()).allSatisfy(t -> assertThat(t.items()).isNotEmpty());
        assertThat(large).isLessThanOrEqualTo(small + 1); // + contagem, que o Spring pula na página incompleta
        assertThat(large).isLessThanOrEqualTo(8);
    }

    // ---------------------------------------------------------------------
    // Permissões e isolamento
    // ---------------------------------------------------------------------

    @Test
    void waiterCannotSeeTheQueueNorChangeStates() {
        Shop s = shop(true);
        s.send(s.waiter1, s.card1, s.table1, item(s.burger, 1));
        UUID ticketId = s.queue(s.cook).content().getFirst().id();

        assertForbidden(() -> s.queue(s.waiter1));
        assertForbidden(() -> tickets.get(s.establishment.getId(), ticketId, s.waiter1));
        assertForbidden(() -> tickets.changeStatus(s.establishment.getId(), ticketId,
                KitchenTicketStatusEnum.READY, s.waiter1));
        assertThat(ticketRepository.findById(ticketId).orElseThrow().getStatus())
                .isEqualTo(KitchenTicketStatusEnum.RECEIVED);
    }

    @Test
    void kitchenRoleOnlyOperatesTheKitchen() {
        Shop s = shop(true);
        UUID establishmentId = s.establishment.getId();

        // Pedidos, cardápio, mesas, histórico, dashboard e funcionários: recusados.
        assertForbidden(() -> s.send(s.cook, s.card1, s.table1, item(s.burger, 1)));
        assertForbidden(() -> orderService.getOrderByCardId(s.card1.getCardCode(), s.cook, null));
        assertForbidden(() -> productService.getAllProducts(s.cook, null));
        assertForbidden(() -> tableService.findByEstablishmentId(establishmentId, s.cook));
        assertForbidden(() -> orderHistory.history(s.cook, null, null, null, null, 0, 20));
        assertForbidden(() -> dashboardService.getDashboard(establishmentId, null, s.cook));
        assertForbidden(() -> members.list(establishmentId, s.cook));
        assertForbidden(() -> kitchens.create(establishmentId, null, s.cook));
    }

    @Test
    void anotherEstablishmentNeverSeesOrChangesTheTickets() {
        Shop a = shop(true);
        Shop b = shop(true);
        a.send(a.waiter1, a.card1, a.table1, item(a.burger, 1));
        UUID ticketA = a.queue(a.cook).content().getFirst().id();

        // B com o próprio estabelecimento: a fila de B não tem o ticket de A.
        assertThat(b.queue(b.cook).content()).isEmpty();
        // B pedindo o ticket de A pelo estabelecimento de B: 404.
        assertThatThrownBy(() -> tickets.get(b.establishment.getId(), ticketA, b.cook))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(KitchenTicketService.CODE_TICKET_NOT_FOUND));
        assertThatThrownBy(() -> tickets.changeStatus(b.establishment.getId(), ticketA,
                KitchenTicketStatusEnum.READY, b.cook))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(KitchenTicketService.CODE_TICKET_NOT_FOUND));
        // B pedindo pelo estabelecimento de A: sem vínculo.
        assertForbidden(() -> a.queue(b.cook));
        assertForbidden(() -> tickets.changeStatus(a.establishment.getId(), ticketA,
                KitchenTicketStatusEnum.READY, b.owner));

        assertThat(ticketRepository.findById(ticketA).orElseThrow().getStatus())
                .isEqualTo(KitchenTicketStatusEnum.RECEIVED);
    }

    @Test
    void ownerCanAssignAndRevokeTheKitchenRole() {
        Shop s = shop(true);
        UUID waiterId = userId(s.waiter2);

        members.changeRole(s.establishment.getId(), waiterId, UserRoleEnum.KITCHEN, s.owner);
        assertThat(s.queue(s.waiter2).content()).isEmpty();

        members.changeRole(s.establishment.getId(), waiterId, UserRoleEnum.WAITER, s.owner);
        assertForbidden(() -> s.queue(s.waiter2));
    }

    // ---------------------------------------------------------------------
    // Estados de produção
    // ---------------------------------------------------------------------

    @Test
    void ticketGoesReceivedThenInPreparationThenReady() {
        Shop s = shop(true);
        s.send(s.waiter1, s.card1, s.table1, item(s.burger, 1));
        UUID id = s.queue(s.cook).content().getFirst().id();

        KitchenTicketResponse preparing = tickets.changeStatus(
                s.establishment.getId(), id, KitchenTicketStatusEnum.IN_PREPARATION, s.cook);
        assertThat(preparing.status()).isEqualTo(KitchenTicketStatusEnum.IN_PREPARATION);
        assertThat(preparing.preparationStartedAt()).isNotNull();
        assertThat(preparing.items()).hasSize(1);

        KitchenTicketResponse ready = tickets.changeStatus(
                s.establishment.getId(), id, KitchenTicketStatusEnum.READY, s.cook);
        assertThat(ready.status()).isEqualTo(KitchenTicketStatusEnum.READY);
        assertThat(ready.readyAt()).isAfterOrEqualTo(ready.preparationStartedAt());
        assertThat(ready.statusChangedAt()).isEqualTo(ready.readyAt());

        assertThatThrownBy(() -> tickets.changeStatus(
                s.establishment.getId(), id, KitchenTicketStatusEnum.IN_PREPARATION, s.cook))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo(KitchenTicketService.CODE_INVALID_TICKET_TRANSITION);
                });
    }

    @Test
    void receivedCanGoStraightToReady() {
        Shop s = shop(true);
        s.send(s.waiter1, s.card1, s.table1, item(s.soda, 1));
        UUID id = s.queue(s.cook).content().getFirst().id();

        KitchenTicketResponse ready = tickets.changeStatus(
                s.establishment.getId(), id, KitchenTicketStatusEnum.READY, s.owner);

        assertThat(ready.status()).isEqualTo(KitchenTicketStatusEnum.READY);
        assertThat(ready.preparationStartedAt()).isNull();
    }

    @Test
    void onlyInPreparationAndReadyAreAcceptedAsTargets() {
        Shop s = shop(true);
        s.send(s.waiter1, s.card1, s.table1, item(s.soda, 1));
        UUID id = s.queue(s.cook).content().getFirst().id();

        for (KitchenTicketStatusEnum target : List.of(KitchenTicketStatusEnum.RECEIVED, KitchenTicketStatusEnum.CANCELED)) {
            assertThatThrownBy(() -> tickets.changeStatus(s.establishment.getId(), id, target, s.cook))
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.getStatus().value()).isEqualTo(400);
                        assertThat(e.getCode()).isEqualTo(KitchenTicketService.CODE_INVALID_TICKET_STATUS);
                    });
        }
    }

    @Test
    void repeatingTheSameStateChangesNothing() {
        Shop s = shop(true);
        s.send(s.waiter1, s.card1, s.table1, item(s.soda, 1));
        UUID id = s.queue(s.cook).content().getFirst().id();

        KitchenTicketResponse first = tickets.changeStatus(
                s.establishment.getId(), id, KitchenTicketStatusEnum.IN_PREPARATION, s.cook);
        KitchenTicketResponse again = tickets.changeStatus(
                s.establishment.getId(), id, KitchenTicketStatusEnum.IN_PREPARATION, s.owner);

        assertThat(again.statusChangedAt()).isEqualTo(first.statusChangedAt());
        assertThat(again.preparationStartedAt()).isEqualTo(first.preparationStartedAt());
    }

    // ---------------------------------------------------------------------
    // Cancelamento da comanda
    // ---------------------------------------------------------------------

    @Test
    void cancelingTheOrderCancelsTicketsStillInProductionButKeepsReadyOnes() {
        Shop s = shop(true);
        OrderModel order = s.send(s.waiter1, s.card1, s.table1, item(s.burger, 1));
        s.send(s.waiter1, s.card1, s.table1, item(s.soda, 1));
        s.send(s.waiter1, s.card1, s.table1, item(s.fries, 1));
        List<KitchenTicketResponse> queue = s.queue(s.cook).content();
        tickets.changeStatus(s.establishment.getId(), queue.get(0).id(), KitchenTicketStatusEnum.READY, s.cook);
        tickets.changeStatus(s.establishment.getId(), queue.get(1).id(), KitchenTicketStatusEnum.IN_PREPARATION, s.cook);

        orderService.cancelByOrderId(order.getId(), "Cliente foi embora", s.waiter1, null);

        assertThat(statusOf(queue.get(0).id())).isEqualTo(KitchenTicketStatusEnum.READY);
        assertThat(statusOf(queue.get(1).id())).isEqualTo(KitchenTicketStatusEnum.CANCELED);
        assertThat(statusOf(queue.get(2).id())).isEqualTo(KitchenTicketStatusEnum.CANCELED);
        assertThat(ticketRepository.findById(queue.get(2).id()).orElseThrow().getCanceledAt()).isNotNull();
        assertThat(s.queue(s.cook).content()).isEmpty();

        KitchenTicketPageResponse canceled = tickets.queue(s.establishment.getId(),
                List.of(KitchenTicketStatusEnum.CANCELED), 0, 50, null, s.cook);
        assertThat(canceled.content()).hasSize(2);

        assertThatThrownBy(() -> tickets.changeStatus(s.establishment.getId(), queue.get(2).id(),
                KitchenTicketStatusEnum.READY, s.cook))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(KitchenTicketService.CODE_TICKET_CANCELED));
        // Nenhuma notificação para tickets cancelados; só a do READY anterior.
        assertThat(notificationRepository.count(org.springframework.data.domain.Example.of(probe(userId(s.waiter1)))))
                .isEqualTo(1);
    }

    // ---------------------------------------------------------------------
    // Notificações
    // ---------------------------------------------------------------------

    @Test
    void readyNotifiesOnlyTheWaiterWhoSentThatTicket() {
        Shop s = shop(true);
        s.send(s.waiter1, s.card1, s.table1, item(s.burger, 1));
        s.send(s.waiter2, s.card1, s.table1, item(s.soda, 1));
        KitchenTicketResponse waiter1Ticket = s.queue(s.cook).content().get(0);

        tickets.changeStatus(s.establishment.getId(), waiter1Ticket.id(), KitchenTicketStatusEnum.READY, s.cook);

        NotificationPageResponse forWaiter1 = notifications.list(s.waiter1, null, false, 0, 20);
        assertThat(forWaiter1.content()).hasSize(1);
        NotificationResponse n = forWaiter1.content().getFirst();
        assertThat(n.type()).isEqualTo(NotificationTypeEnum.ORDER_READY);
        assertThat(n.ticketId()).isEqualTo(waiter1Ticket.id());
        assertThat(n.orderId()).isEqualTo(waiter1Ticket.orderId());
        assertThat(n.ticketNumber()).isEqualTo(1L);
        assertThat(n.tableNumber()).isEqualTo(4);
        assertThat(n.cardCode()).isEqualTo(s.card1.getCardCode());
        assertThat(n.message()).isEqualTo("Pedido #1 pronto - Mesa 4 - Cartão " + s.card1.getCardCode() + ".");
        assertThat(n.read()).isFalse();
        assertThat(forWaiter1.unreadCount()).isEqualTo(1);

        assertThat(notifications.list(s.waiter2, null, false, 0, 20).content()).isEmpty();
        assertThat(notifications.list(s.owner, null, false, 0, 20).content()).isEmpty();
        assertThat(notifications.list(s.cook, null, false, 0, 20).content()).isEmpty();
    }

    @Test
    void concurrentReadyMarksCreateASingleNotification() throws Exception {
        Shop s = shop(true);
        s.send(s.waiter1, s.card1, s.table1, item(s.burger, 1));
        UUID id = s.queue(s.cook).content().getFirst().id();

        List<Callable<Boolean>> calls = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String actor = i % 2 == 0 ? s.cook : s.owner;
            calls.add(() -> tickets.changeStatus(s.establishment.getId(), id, KitchenTicketStatusEnum.READY, actor)
                    .status() == KitchenTicketStatusEnum.READY);
        }

        assertThat(runTogether(calls)).containsOnly(true);
        assertThat(notifications.list(s.waiter1, null, false, 0, 20).content()).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from notifications where ticket_id = ?", Long.class, id))
                .isEqualTo(1L);
    }

    @Test
    void concurrentPreparationAndReadyEndReadyWithOneNotification() throws Exception {
        Shop s = shop(true);
        s.send(s.waiter1, s.card1, s.table1, item(s.burger, 1));
        UUID id = s.queue(s.cook).content().getFirst().id();

        List<Callable<String>> calls = List.of(
                () -> attempt(() -> tickets.changeStatus(s.establishment.getId(), id,
                        KitchenTicketStatusEnum.IN_PREPARATION, s.cook)),
                () -> attempt(() -> tickets.changeStatus(s.establishment.getId(), id,
                        KitchenTicketStatusEnum.READY, s.owner)));

        List<String> results = runTogether(calls);

        // Se o READY passou antes, o IN_PREPARATION é recusado (409); nunca volta.
        assertThat(results).allMatch(r -> r.equals("OK") || r.equals(KitchenTicketService.CODE_INVALID_TICKET_TRANSITION));
        assertThat(statusOf(id)).isEqualTo(KitchenTicketStatusEnum.READY);
        assertThat(jdbc.queryForObject("select count(*) from notifications where ticket_id = ?", Long.class, id))
                .isEqualTo(1L);
    }

    @Test
    void waiterReadsAndMarksOnlyTheirOwnNotifications() {
        Shop s = shop(true);
        s.send(s.waiter1, s.card1, s.table1, item(s.burger, 1));
        s.send(s.waiter1, s.card1, s.table1, item(s.soda, 1));
        for (KitchenTicketResponse t : s.queue(s.cook).content()) {
            tickets.changeStatus(s.establishment.getId(), t.id(), KitchenTicketStatusEnum.READY, s.cook);
        }

        NotificationPageResponse page = notifications.list(s.waiter1, null, false, 0, 20);
        assertThat(page.content()).extracting(NotificationResponse::ticketNumber).containsExactly(2L, 1L);
        assertThat(notifications.unreadCount(s.waiter1, null).unreadCount()).isEqualTo(2);

        UUID newest = page.content().getFirst().id();
        assertThatThrownBy(() -> notifications.markRead(newest, s.waiter2, null))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(NotificationService.CODE_NOTIFICATION_NOT_FOUND));

        NotificationResponse read = notifications.markRead(newest, s.waiter1, null);
        assertThat(read.read()).isTrue();
        Instant readAt = read.readAt();
        assertThat(notifications.markRead(newest, s.waiter1, null).readAt()).isEqualTo(readAt);
        assertThat(notifications.unreadCount(s.waiter1, null).unreadCount()).isEqualTo(1);
        assertThat(notifications.list(s.waiter1, null, true, 0, 20).content())
                .extracting(NotificationResponse::ticketNumber).containsExactly(1L);

        assertThat(notifications.markAllRead(s.waiter1, null).unreadCount()).isZero();
        assertThat(notifications.unreadCount(s.waiter1, null).unreadCount()).isZero();
        assertThat(notifications.list(s.waiter1, null, false, 0, 1).hasNext()).isTrue();
    }

    @Test
    void notificationsOfAnotherEstablishmentAreNotVisibleInTheContext() {
        Shop a = shop(true);
        Shop b = shop(true);
        // O garçom 1 de A também trabalha em B.
        link(userRepository.findByEmail(a.waiter1).orElseThrow(), b.establishment, UserRoleEnum.WAITER);
        a.send(a.waiter1, a.card1, a.table1, item(a.burger, 1));
        tickets.changeStatus(a.establishment.getId(), a.queue(a.cook).content().getFirst().id(),
                KitchenTicketStatusEnum.READY, a.cook);

        assertThat(notifications.list(a.waiter1, a.establishment.getId().toString(), false, 0, 20).content()).hasSize(1);
        assertThat(notifications.list(a.waiter1, b.establishment.getId().toString(), false, 0, 20).content()).isEmpty();
        UUID id = notifications.list(a.waiter1, a.establishment.getId().toString(), false, 0, 20).content().getFirst().id();
        assertThatThrownBy(() -> notifications.markRead(id, a.waiter1, b.establishment.getId().toString()))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void afterReconnectingTheRestApiReturnsTheCurrentState() {
        // O tempo real é só aviso: tudo que aconteceu sem conexão está na API.
        Shop s = shop(true);
        s.send(s.waiter1, s.card1, s.table1, item(s.burger, 1));
        UUID id = s.queue(s.cook).content().getFirst().id();
        tickets.changeStatus(s.establishment.getId(), id, KitchenTicketStatusEnum.READY, s.cook);

        assertThat(tickets.get(s.establishment.getId(), id, s.cook).status()).isEqualTo(KitchenTicketStatusEnum.READY);
        assertThat(notifications.unreadCount(s.waiter1, null).unreadCount()).isEqualTo(1);
    }

    // ---------------------------------------------------------------------
    // Apoio
    // ---------------------------------------------------------------------

    private static String attempt(Runnable action) {
        try {
            action.run();
            return "OK";
        } catch (ApiException e) {
            return e.getCode();
        }
    }

    private static void assertForbidden(Runnable action) {
        assertThatThrownBy(action::run).satisfies(e -> {
            if (e instanceof ApiException api) {
                assertThat(api.getStatus().value()).isEqualTo(403);
            } else {
                assertThat(e).isInstanceOf(ResponseStatusException.class);
                assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(403);
            }
        });
    }

    private com.lucasmaciel404.pdv_api.model.NotificationModel probe(UUID recipient) {
        com.lucasmaciel404.pdv_api.model.NotificationModel probe = new com.lucasmaciel404.pdv_api.model.NotificationModel();
        probe.setRecipientUserId(recipient);
        return probe;
    }

    private KitchenTicketStatusEnum statusOf(UUID ticketId) {
        return ticketRepository.findById(ticketId).orElseThrow().getStatus();
    }

    private long countKitchens(UUID establishmentId) {
        return jdbc.queryForObject("select count(*) from kitchens where establishment_id = ?", Long.class, establishmentId);
    }

    private Statistics statistics() {
        return entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    }

    private long statementsFor(Runnable action) {
        Statistics statistics = statistics();
        statistics.clear();
        action.run();
        return statistics.getPrepareStatementCount();
    }

    private static <T> List<T> runTogether(List<Callable<T>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> call : calls) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private static PedidoDTO item(ProductModel product, int quantity) {
        return new PedidoDTO(product.getId(), quantity, null);
    }

    private UUID userId(String email) {
        return userRepository.findByEmail(email).orElseThrow().getId();
    }

    private Shop shop(boolean withKitchen) {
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
        s.waiter1Name = "Ana " + suffix;
        s.waiter1 = member(s.establishment, s.waiter1Name, UserRoleEnum.WAITER);
        s.waiter2Name = "Bruno " + suffix;
        s.waiter2 = member(s.establishment, s.waiter2Name, UserRoleEnum.WAITER);
        s.cook = member(s.establishment, "cook-" + suffix, UserRoleEnum.KITCHEN);
        s.table1 = table(s.establishment, 4);
        s.card1 = card(s.establishment, "NFC-" + suffix);
        s.burger = product(s.establishment, "Hambúrguer", "30.00");
        s.soda = product(s.establishment, "Refrigerante", "8.00");
        s.fries = product(s.establishment, "Batata", "18.00");

        if (withKitchen) {
            kitchens.create(s.establishment.getId(), null, s.owner);
        }
        return s;
    }

    private String member(Establishment e, String name, UserRoleEnum role) {
        UserModel user = new UserModel();
        user.setName(name);
        user.setEmail(name.replace(' ', '.').toLowerCase() + "@test.com");
        user.setPassword("not-used");
        user.setRole(UserRoleEnum.USER);
        user = userRepository.save(user);
        link(user, e, role);
        return user.getEmail();
    }

    private void link(UserModel user, Establishment e, UserRoleEnum role) {
        UserEstablishment link = new UserEstablishment();
        link.setUser(user);
        link.setEstablishment(e);
        link.setRole(role);
        linkRepository.save(link);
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
        String waiter1;
        String waiter1Name;
        String waiter2;
        String waiter2Name;
        String cook;
        TableModel table1;
        CardModel card1;
        ProductModel burger;
        ProductModel soda;
        ProductModel fries;

        OrderModel send(String who, CardModel card, TableModel table, PedidoDTO... items) {
            return orderService.addItemsToOrder(card.getCardCode(), table.getId(), List.of(items), who,
                    establishment.getId().toString());
        }

        KitchenTicketPageResponse queue(String who) {
            return tickets.queue(establishment.getId(), null, 0, 50, Sort.Direction.ASC, who);
        }
    }
}
