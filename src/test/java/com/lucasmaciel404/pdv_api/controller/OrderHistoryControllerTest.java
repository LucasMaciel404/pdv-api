package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.exception.GlobalExceptionHandler;
import com.lucasmaciel404.pdv_api.model.CardModel;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.OrderItemsModel;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.TableModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.OrderItemsRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRepository.OrderPaymentTotals;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.OrderHistoryService;
import com.lucasmaciel404.pdv_api.support.TestAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /order/history com o serviço e o resolvedor de contexto reais e
 * repositórios simulados (sem banco): autorização, isolamento, validação dos
 * parâmetros, parâmetros entregues à consulta paginada e cálculo da resposta.
 * Filtros, paginação e ordenação no PostgreSQL: OrderHistoryIntegrationTest.
 */
class OrderHistoryControllerTest {

    private static final String HEADER = EstablishmentContextResolver.HEADER;
    private static final String URL = "/order/history";

    private OrderRepository orderRepository;
    private OrderItemsRepository itemsRepository;
    private OrderPaymentRepository paymentRepository;
    private UserRepository userRepository;
    private UserEstablishmentRepository linkRepository;
    private MockMvc mockMvc;

    private final Map<UUID, List<UserEstablishment>> linksByUser = new HashMap<>();

    private Establishment establishmentA;
    private Establishment establishmentB;
    private UserModel ownerA;
    private UserModel waiterA;
    private UserModel plainA;
    private UserModel ownerAB;
    private UserModel ownerB;
    private UserModel lonely;

    @BeforeEach
    void setUp() {
        orderRepository = mock(OrderRepository.class);
        itemsRepository = mock(OrderItemsRepository.class);
        paymentRepository = mock(OrderPaymentRepository.class);
        userRepository = mock(UserRepository.class);
        linkRepository = mock(UserEstablishmentRepository.class);

        AccessService accessService = TestAccess.accessService(userRepository, linkRepository);
        EstablishmentContextResolver resolver = new EstablishmentContextResolver(accessService, linkRepository);
        OrderHistoryService service =
                new OrderHistoryService(orderRepository, itemsRepository, paymentRepository, resolver,
                        mock(com.lucasmaciel404.pdv_api.repository.OrderPaymentRefundRepository.class));

        mockMvc = MockMvcBuilders.standaloneSetup(new OrderHistoryController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        establishmentA = establishment("Bar A");
        establishmentB = establishment("Bar B");

        ownerA = user("owner-a@test.com");
        waiterA = user("waiter-a@test.com");
        plainA = user("plain-a@test.com");
        ownerAB = user("owner-ab@test.com");
        ownerB = user("owner-b@test.com");
        lonely = user("lonely@test.com");

        link(ownerA, establishmentA, UserRoleEnum.OWNER);
        link(waiterA, establishmentA, UserRoleEnum.WAITER);
        link(plainA, establishmentA, UserRoleEnum.USER);
        link(ownerAB, establishmentA, UserRoleEnum.OWNER);
        link(ownerAB, establishmentB, UserRoleEnum.WAITER);
        link(ownerB, establishmentB, UserRoleEnum.OWNER);
        linksByUser.forEach((id, links) -> when(linkRepository.findAllByUser_Id(id)).thenReturn(links));

        page(List.of());
        when(paymentRepository.sumByOrderAndStatus(anyCollection())).thenReturn(List.of());
        when(itemsRepository.findAllByOrder_IdIn(anyCollection())).thenReturn(List.of());
    }

    // ---------------------------------------------------------------------
    // Autorização e isolamento
    // ---------------------------------------------------------------------

    @Test
    void ownerAndWaiterReadOnlyTheirOwnEstablishment() throws Exception {
        perform(get(URL).header(HEADER, establishmentA.getId()), ownerA).andExpect(status().isOk());
        perform(get(URL), waiterA).andExpect(status().isOk());

        ArgumentCaptor<UUID> establishment = ArgumentCaptor.forClass(UUID.class);
        verify(orderRepository, times(2))
                .findHistory(establishment.capture(), anyCollection(), any(), any(), any());
        assertThat(establishment.getAllValues()).containsOnly(establishmentA.getId());
    }

    @Test
    void anotherEstablishmentIdInTheHeaderIsRejectedWithoutQuerying() throws Exception {
        perform(get(URL).header(HEADER, establishmentB.getId()), ownerA)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEMBERSHIP_REQUIRED"));

        perform(get(URL).header(HEADER, establishmentA.getId()), ownerB)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEMBERSHIP_REQUIRED"));

        perform(get(URL), lonely)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEMBERSHIP_REQUIRED"));

        verifyNoInteractions(orderRepository, itemsRepository, paymentRepository);
    }

    @Test
    void userRoleWithoutOrderPermissionIsForbidden() throws Exception {
        perform(get(URL), plainA)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        verifyNoInteractions(orderRepository);
    }

    @Test
    void severalMembershipsRequireTheHeaderAndUseOnlyTheSelectedOne() throws Exception {
        perform(get(URL), ownerAB)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ESTABLISHMENT_CONTEXT_REQUIRED"));

        perform(get(URL).header(HEADER, "not-a-uuid"), ownerAB)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ESTABLISHMENT_ID"));

        // WAITER em B também consulta o histórico de B.
        perform(get(URL).header(HEADER, establishmentB.getId()), ownerAB).andExpect(status().isOk());
        verify(orderRepository).findHistory(eq(establishmentB.getId()), anyCollection(), any(), any(), any());
        verify(orderRepository, never()).findHistory(eq(establishmentA.getId()), anyCollection(), any(), any(), any());
    }

    // ---------------------------------------------------------------------
    // Parâmetros entregues à consulta
    // ---------------------------------------------------------------------

    @Test
    void defaultsAreAllStatusesWholePeriodFirstPageOfTwentyNewestFirst() throws Exception {
        perform(get(URL), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.totalPages").value(0))
                .andExpect(jsonPath("$.hasNext").value(false));

        Query query = captureQuery();
        assertThat(query.statuses).containsExactlyInAnyOrder(OrderStatusEnum.values());
        assertThat(query.from).isEqualTo(LocalDateTime.of(1970, 1, 1, 0, 0));
        assertThat(query.to).isEqualTo(LocalDateTime.of(9999, 12, 31, 0, 0));
        assertThat(query.pageable.getPageNumber()).isZero();
        assertThat(query.pageable.getPageSize()).isEqualTo(20);
        assertThat(query.pageable.getSort()).isEqualTo(
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));

        // Página vazia: nenhuma consulta de itens nem de pagamentos.
        verifyNoInteractions(itemsRepository, paymentRepository);
    }

    @Test
    void periodIsInclusiveByCreationDateAndStatusesAcceptListOrRepetition() throws Exception {
        perform(get(URL)
                .param("startDate", "2026-11-01")
                .param("endDate", "2026-11-28")
                .param("status", "CLOSED,CANCELED")
                .param("page", "2")
                .param("size", "5"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(5));

        Query query = captureQuery();
        assertThat(query.statuses).containsExactlyInAnyOrder(OrderStatusEnum.CLOSED, OrderStatusEnum.CANCELED);
        assertThat(query.from).isEqualTo(LocalDateTime.of(2026, 11, 1, 0, 0));
        assertThat(query.to).isEqualTo(LocalDateTime.of(2026, 11, 29, 0, 0));
        assertThat(query.pageable.getPageNumber()).isEqualTo(2);
        assertThat(query.pageable.getPageSize()).isEqualTo(5);

        perform(get(URL).param("status", "OPEN").param("status", "CLOSED")
                .param("startDate", "2026-11-28").param("endDate", "2026-11-28"), ownerA)
                .andExpect(status().isOk());
    }

    // ---------------------------------------------------------------------
    // Parâmetros inválidos
    // ---------------------------------------------------------------------

    @Test
    void invalidDatesAreRejected() throws Exception {
        for (String date : List.of("28/11/2026", "2026-02-30", "2026-13-01", "ontem")) {
            perform(get(URL).param("startDate", date), ownerA)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        }

        perform(get(URL).param("startDate", "2026-11-28").param("endDate", "2026-11-27"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(OrderHistoryService.CODE_INVALID_DATE_RANGE));

        perform(get(URL).param("startDate", "1969-12-31"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(OrderHistoryService.CODE_INVALID_DATE_RANGE));

        perform(get(URL).param("endDate", "9999-12-31"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(OrderHistoryService.CODE_INVALID_DATE_RANGE));

        verify(orderRepository, never()).findHistory(any(), anyCollection(), any(), any(), any());
    }

    @Test
    void invalidStatusAndPaginationAreRejected() throws Exception {
        perform(get(URL).param("status", "PAID"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        perform(get(URL).param("page", "x"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        for (String[] params : List.of(new String[]{"page", "-1"}, new String[]{"size", "0"},
                new String[]{"size", "101"})) {
            perform(get(URL).param(params[0], params[1]), ownerA)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(OrderHistoryService.CODE_INVALID_PAGINATION));
        }

        perform(get(URL).param("size", "100"), ownerA).andExpect(status().isOk());
    }

    // ---------------------------------------------------------------------
    // Resposta
    // ---------------------------------------------------------------------

    @Test
    void closedOrderUsesFrozenValuesAndOpenOrderUsesServerTotals() throws Exception {
        OrderModel closed = order(OrderStatusEnum.CLOSED, 7, "NFC-7", LocalDateTime.of(2026, 11, 28, 20, 0));
        closed.setClosedAt(LocalDateTime.of(2026, 11, 28, 21, 30));
        closed.setSubtotalAmount(new BigDecimal("50.00"));
        closed.setServiceFeePercentage(new BigDecimal("10.00"));
        closed.setServiceFeeAmount(new BigDecimal("5.00"));
        closed.setTotalAmount(new BigDecimal("55.00"));
        closed.setServiceFeePercentageFrozen(true);

        OrderModel open = order(OrderStatusEnum.OPEN, 3, "NFC-3", LocalDateTime.of(2026, 11, 29, 10, 0));
        OrderItemsModel beers = item(open, "12.50", 2);

        OrderModel legacy = order(OrderStatusEnum.CLOSED, 1, null, LocalDateTime.of(2026, 1, 5, 12, 0));
        legacy.setTotalAmount(new BigDecimal("30.00"));
        legacy.setSubtotalAmount(new BigDecimal("30.00"));

        page(List.of(open, closed, legacy));
        when(itemsRepository.findAllByOrder_IdIn(anyCollection())).thenReturn(List.of(beers));
        when(paymentRepository.sumByOrderAndStatus(anyCollection())).thenReturn(List.of(
                totals(closed, PaymentStatusEnum.CONFIRMED, "55.00", 2),
                totals(open, PaymentStatusEnum.CONFIRMED, "10.00", 1),
                totals(open, PaymentStatusEnum.DEVICE_REPORTED, "7.50", 1),
                totals(open, PaymentStatusEnum.REJECTED, "3.00", 1)
        ));

        perform(get(URL), waiterA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(3))
                // Aberta: 2 × 12,50 = 25,00 + 10% do estabelecimento = 27,50.
                .andExpect(jsonPath("$.content[0].orderId").value(open.getId().toString()))
                .andExpect(jsonPath("$.content[0].status").value("OPEN"))
                .andExpect(jsonPath("$.content[0].tableNumber").value(3))
                .andExpect(jsonPath("$.content[0].cardCode").value("NFC-3"))
                .andExpect(jsonPath("$.content[0].createdAt").exists())
                .andExpect(jsonPath("$.content[0].closedAt").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.content[0].subtotalAmount").value(25.00))
                .andExpect(jsonPath("$.content[0].serviceFeePercentage").value(10.00))
                .andExpect(jsonPath("$.content[0].serviceFeeAmount").value(2.50))
                .andExpect(jsonPath("$.content[0].totalAmount").value(27.50))
                .andExpect(jsonPath("$.content[0].paidAmount").value(10.00))
                .andExpect(jsonPath("$.content[0].pendingAmount").value(7.50))
                .andExpect(jsonPath("$.content[0].balanceDue").value(17.50))
                .andExpect(jsonPath("$.content[0].legacyUntracked").value(false))
                // Fechada: valores gravados no fechamento.
                .andExpect(jsonPath("$.content[1].status").value("CLOSED"))
                .andExpect(jsonPath("$.content[1].closedAt").exists())
                .andExpect(jsonPath("$.content[1].totalAmount").value(55.00))
                .andExpect(jsonPath("$.content[1].serviceFeeAmount").value(5.00))
                .andExpect(jsonPath("$.content[1].paidAmount").value(55.00))
                .andExpect(jsonPath("$.content[1].balanceDue").value(0.00))
                // Fechada antes do módulo de pagamentos: sem cartão, saldo 0.
                .andExpect(jsonPath("$.content[2].cardCode").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.content[2].totalAmount").value(30.00))
                .andExpect(jsonPath("$.content[2].balanceDue").value(0.00))
                .andExpect(jsonPath("$.content[2].legacyUntracked").value(true));

        // Uma consulta de itens (só a comanda aberta) e uma de pagamentos para a página.
        ArgumentCaptor<Collection<UUID>> itemIds = collectionCaptor();
        verify(itemsRepository, times(1)).findAllByOrder_IdIn(itemIds.capture());
        assertThat(itemIds.getValue()).containsExactly(open.getId());

        ArgumentCaptor<Collection<UUID>> paymentIds = collectionCaptor();
        verify(paymentRepository, times(1)).sumByOrderAndStatus(paymentIds.capture());
        assertThat(paymentIds.getValue()).containsExactly(open.getId(), closed.getId(), legacy.getId());

        verify(itemsRepository, never()).findAllByOrder_Id(any());
        verify(paymentRepository, never()).sumAmount(any(), any());
        verify(paymentRepository, never()).findAllByOrder_IdOrderByCreatedAtAsc(any());
    }

    @Test
    void waivedServiceFeeAndPaginationMetadataComeFromTheServer() throws Exception {
        OrderModel open = order(OrderStatusEnum.OPEN, 4, "NFC-4", LocalDateTime.of(2026, 11, 29, 9, 0));
        open.setServiceFeeWaived(true);
        OrderItemsModel snack = item(open, "5.00", 3);

        doAnswer(inv -> new PageImpl<>(List.of(open), inv.getArgument(4, Pageable.class), 41))
                .when(orderRepository).findHistory(any(), anyCollection(), any(), any(), any());
        when(itemsRepository.findAllByOrder_IdIn(anyCollection())).thenReturn(List.of(snack));

        perform(get(URL).param("page", "1").param("size", "20"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].serviceFeeWaived").value(true))
                .andExpect(jsonPath("$.content[0].serviceFeeAmount").value(0.00))
                .andExpect(jsonPath("$.content[0].totalAmount").value(15.00))
                .andExpect(jsonPath("$.content[0].balanceDue").value(15.00))
                .andExpect(jsonPath("$.content[0].pendingAmount").value(0.00))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.totalElements").value(41))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.hasNext").value(true));
    }

    // ---------------------------------------------------------------------
    // Auxiliares
    // ---------------------------------------------------------------------

    private record Query(Collection<OrderStatusEnum> statuses, LocalDateTime from, LocalDateTime to,
                         Pageable pageable) {
    }

    @SuppressWarnings("unchecked")
    private Query captureQuery() {
        ArgumentCaptor<Collection<OrderStatusEnum>> statuses = ArgumentCaptor.forClass(Collection.class);
        ArgumentCaptor<LocalDateTime> from = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> to = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(orderRepository).findHistory(eq(establishmentA.getId()), statuses.capture(), from.capture(),
                to.capture(), pageable.capture());
        return new Query(statuses.getValue(), from.getValue(), to.getValue(), pageable.getValue());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ArgumentCaptor<Collection<UUID>> collectionCaptor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(Collection.class);
    }

    /** doAnswer: re-stubar com when() chamaria o stub anterior com argumentos nulos. */
    private void page(List<OrderModel> orders) {
        doAnswer(inv -> {
            Pageable pageable = inv.getArgument(4, Pageable.class);
            Page<OrderModel> page = new PageImpl<>(orders, pageable, orders.size());
            return page;
        }).when(orderRepository).findHistory(any(), anyCollection(), any(), any(), any());
    }

    private OrderModel order(OrderStatusEnum status, int tableNumber, String cardCode, LocalDateTime createdAt) {
        TableModel table = new TableModel();
        table.setId(UUID.randomUUID());
        table.setNumber(tableNumber);
        table.setEstablishment(establishmentA);

        OrderModel order = new OrderModel();
        order.setId(UUID.randomUUID());
        order.setStatus(status);
        order.setTable(table);
        order.setEstablishment(establishmentA);
        order.setCreatedAt(createdAt);

        if (cardCode != null) {
            CardModel card = new CardModel();
            card.setId(UUID.randomUUID());
            card.setCardCode(cardCode);
            card.setEstablishment(establishmentA);
            order.setCard(card);
        }
        return order;
    }

    private static OrderItemsModel item(OrderModel order, String unitPrice, int quantity) {
        OrderItemsModel item = new OrderItemsModel();
        item.setId(UUID.randomUUID());
        item.setOrder(order);
        item.setUnitPrice(new BigDecimal(unitPrice));
        item.setQuantity(quantity);
        return item;
    }

    private static OrderPaymentTotals totals(OrderModel order, PaymentStatusEnum status, String amount, long count) {
        return new OrderPaymentTotals() {
            @Override public UUID getOrderId() { return order.getId(); }
            @Override public PaymentStatusEnum getStatus() { return status; }
            @Override public BigDecimal getAmount() { return new BigDecimal(amount); }
            @Override public long getPayments() { return count; }
        };
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, UserModel as) throws Exception {
        return mockMvc.perform(request.principal(
                new UsernamePasswordAuthenticationToken(as.getEmail(), null, List.of())));
    }

    private Establishment establishment(String name) {
        Establishment e = new Establishment();
        e.setId(UUID.randomUUID());
        e.setName(name);
        e.setActive(true);
        e.setDefaultServiceFeePercentage(BigDecimal.TEN);
        return e;
    }

    private UserModel user(String email) {
        UserModel user = new UserModel();
        user.setId(UUID.randomUUID());
        user.setEmail(email);
        user.setName(email);
        user.setActive(true);
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
        linksByUser.put(user.getId(), new ArrayList<>());
        return user;
    }

    private void link(UserModel user, Establishment establishment, UserRoleEnum role) {
        UserEstablishment link = new UserEstablishment();
        link.setId(UUID.randomUUID());
        link.setUser(user);
        link.setEstablishment(establishment);
        link.setRole(role);
        linksByUser.get(user.getId()).add(link);
        when(linkRepository.findByUser_IdAndEstablishment_Id(user.getId(), establishment.getId()))
                .thenReturn(Optional.of(link));
    }
}
