package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TableStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.mapper.EstablishmentMapper;
import com.lucasmaciel404.pdv_api.exception.GlobalExceptionHandler;
import com.lucasmaciel404.pdv_api.model.CardModel;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.OrderItemsModel;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.ProductModel;
import com.lucasmaciel404.pdv_api.model.TableModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.CardRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderItemsRepository;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.repository.ProductRepository;
import com.lucasmaciel404.pdv_api.repository.TableRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.EstablishmentJoinRequestService;
import com.lucasmaciel404.pdv_api.service.EstablishmentService;
import com.lucasmaciel404.pdv_api.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.security.Principal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Isolamento das rotas /order/** por estabelecimento, com os serviços reais e
 * repositórios simulados.
 *
 * <pre>
 * Estabelecimento A: ownerA (OWNER), waiterA (WAITER), plainA (USER)
 *   mesa A (ativa, com cartão NFC-A e pedido aberto), mesa A2 (ativa, livre),
 *   mesa A-off (inativa), cartão NFC-A, NFC-A2 (livre), NFC-A-OFF (inativo),
 *   produto A, produto A-off (inativo)
 * Estabelecimento B: ownerB (OWNER), mesa B com cartão NFC-B e pedido aberto,
 *   produto B
 * lonely: nenhum vínculo
 * </pre>
 */
class OrderAccessControlTest {

    private static final String HEADER = EstablishmentContextResolver.HEADER;

    private OrderRepository orderRepository;
    private TableRepository tableRepository;
    private CardRepository cardRepository;
    private OrderItemsRepository orderItemsRepository;
    private ProductRepository productRepository;
    private UserRepository userRepository;
    private UserEstablishmentRepository userEstablishmentRepository;
    private MockMvc mockMvc;

    private final Map<UUID, List<UserEstablishment>> linksByUser = new HashMap<>();

    private Establishment establishmentA;
    private Establishment establishmentB;
    private UserModel ownerA;
    private UserModel waiterA;
    private UserModel plainA;
    private UserModel ownerB;
    private UserModel lonely;

    private TableModel tableA;
    private TableModel tableA2;
    private TableModel tableAOff;
    private TableModel tableB;
    private CardModel cardA;
    private CardModel cardA2;
    private CardModel cardAOff;
    private CardModel cardB;
    private ProductModel productA;
    private ProductModel productAOff;
    private ProductModel productB;
    private OrderModel orderA;
    private final com.lucasmaciel404.pdv_api.repository.OrderPaymentRepository paymentRepository =
            mock(com.lucasmaciel404.pdv_api.repository.OrderPaymentRepository.class);
    private OrderModel orderB;
    private OrderItemsModel itemA;
    private OrderItemsModel itemB;

    @BeforeEach
    void setUp() {
        orderRepository = mock(OrderRepository.class);
        tableRepository = mock(TableRepository.class);
        cardRepository = mock(CardRepository.class);
        orderItemsRepository = mock(OrderItemsRepository.class);
        productRepository = mock(ProductRepository.class);
        userRepository = mock(UserRepository.class);
        userEstablishmentRepository = mock(UserEstablishmentRepository.class);

        AccessService accessService = com.lucasmaciel404.pdv_api.support.TestAccess.accessService(userRepository, userEstablishmentRepository);
        EstablishmentContextResolver resolver =
                new EstablishmentContextResolver(accessService, userEstablishmentRepository);

        OrderService orderService = new OrderService(
                orderRepository, tableRepository, cardRepository,
                orderItemsRepository, productRepository, resolver, accessService,
                new com.lucasmaciel404.pdv_api.service.payment.OrderPaymentService(orderRepository, orderItemsRepository,
                        paymentRepository, resolver,
                        mock(com.lucasmaciel404.pdv_api.repository.OrderAuditEventRepository.class),
                        mock(com.lucasmaciel404.pdv_api.repository.OrderPaymentDeviceIncidentRepository.class),
                        mock(com.lucasmaciel404.pdv_api.service.infinitepay.InfinitePayConfigService.class),
                        new com.lucasmaciel404.pdv_api.service.crypto.DocumentCipher("", ""),
                        java.time.Clock.systemUTC(),
                        mock(com.lucasmaciel404.pdv_api.repository.OrderPaymentRefundRepository.class)),
                mock(com.lucasmaciel404.pdv_api.service.kitchen.KitchenTicketService.class));

        EstablishmentService establishmentService = com.lucasmaciel404.pdv_api.support.TestAccess.establishmentService(
                mock(EstablishmentRepository.class),
                userEstablishmentRepository,
                userRepository,
                mock(EstablishmentJoinRequestService.class),
                accessService
        );

        mockMvc = MockMvcBuilders.standaloneSetup(
                        new OrderController(orderService),
                        new EstablishmentController(
                                establishmentService,
                                new EstablishmentMapper(),
                                userEstablishmentRepository
                        )
                )
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        establishmentA = establishment("Bar A");
        establishmentB = establishment("Bar B");

        ownerA = user("owner-a@test.com");
        waiterA = user("waiter-a@test.com");
        plainA = user("plain-a@test.com");
        ownerB = user("owner-b@test.com");
        lonely = user("lonely@test.com");

        link(ownerA, establishmentA, UserRoleEnum.OWNER);
        link(waiterA, establishmentA, UserRoleEnum.WAITER);
        link(plainA, establishmentA, UserRoleEnum.USER);
        link(ownerB, establishmentB, UserRoleEnum.OWNER);
        linksByUser.forEach((id, links) ->
                when(userEstablishmentRepository.findAllByUser_Id(id)).thenReturn(links));

        cardA = card(establishmentA, "NFC-A", true);
        cardA2 = card(establishmentA, "NFC-A2", true);
        cardAOff = card(establishmentA, "NFC-A-OFF", false);
        cardB = card(establishmentB, "NFC-B", true);

        tableA = table(establishmentA, 1, true);
        tableA2 = table(establishmentA, 2, true);
        tableAOff = table(establishmentA, 3, false);
        tableB = table(establishmentB, 1, true);

        productA = product(establishmentA, "Cerveja A", true);
        productAOff = product(establishmentA, "Fora de linha", false);
        productB = product(establishmentB, "Cerveja B", true);

        // Comandas abertas: o cartão pertence ao pedido (V2), não à mesa.
        orderA = order(establishmentA, tableA, cardA);
        orderB = order(establishmentB, tableB, cardB);
        itemA = item(orderA, productA);
        itemB = item(orderB, productB);

        when(orderRepository.save(any(OrderModel.class))).thenAnswer(i -> i.getArgument(0));
        when(tableRepository.save(any(TableModel.class))).thenAnswer(i -> i.getArgument(0));
        when(orderItemsRepository.saveAll(any())).thenAnswer(i -> i.getArgument(0));
    }

    // ---------- acesso autorizado no próprio estabelecimento ----------

    @Test
    void ownerAndWaiterReadOrderOfOwnEstablishment() throws Exception {
        for (UserModel member : List.of(ownerA, waiterA)) {
            perform(get("/order/by-card/NFC-A"), member)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.orderId").value(orderA.getId().toString()))
                    .andExpect(jsonPath("$.tableNumber").value(1))
                    .andExpect(jsonPath("$.status").value("OPEN"))
                    .andExpect(jsonPath("$.items[0].product.name").value("Cerveja A"))
                    .andExpect(jsonPath("$.subtotalAmount").value(25.00));
        }
    }

    @Test
    void waiterAddsItemsToOwnEstablishmentOrder() throws Exception {
        perform(addItems("NFC-A", tableA.getId(), productA.getId()), waiterA)
                .andExpect(status().isOk())
                // Visão da comanda (mesmo formato de GET /order/by-card), não a entidade.
                .andExpect(jsonPath("$.orderId").value(orderA.getId().toString()))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.tableNumber").value(1))
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.establishment").doesNotExist());

        verify(orderItemsRepository).saveAll(any());
    }

    @Test
    void waiterOpensOrderWithOwnCardAndTable() throws Exception {
        perform(post("/order/by-card/NFC-A2")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"table\":\"" + tableA2.getId() + "\"}"), waiterA)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.tableNumber").value(2));
    }

    @Test
    void memberClosesOrderOfOwnEstablishment() throws Exception {
        // T9: só fecha com saldo zero (pagamentos confirmados = total).
        when(paymentRepository.sumAmount(orderA.getId(),
                com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum.CONFIRMED))
                .thenReturn(new java.math.BigDecimal("27.50"));

        perform(post("/order/close/" + orderA.getId()), ownerA)
                .andExpect(status().isNoContent());

        assertThat(orderA.getStatus()).isEqualTo(OrderStatusEnum.CLOSED);
        assertThat(orderA.getTotalAmount()).isEqualByComparingTo("27.50");
    }

    @Test
    void memberRemovesItemOfOwnEstablishmentOrder() throws Exception {
        perform(delete("/order/items/" + itemA.getId()), waiterA)
                .andExpect(status().isNoContent());

        verify(orderItemsRepository).delete(itemA);
    }

    // ---------- sem vínculo / papel sem permissão ----------

    @Test
    void userWithoutMembershipGets403OnEveryOrderRoute() throws Exception {
        for (MockHttpServletRequestBuilder request : allOrderRoutesFor(
                "NFC-A", tableA.getId(), productA.getId(), orderA.getId(), itemA.getId())) {
            perform(request, lonely)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("MEMBERSHIP_REQUIRED"));
        }

        assertNothingChanged();
    }

    @Test
    void membershipWithoutOrderRoleGets403() throws Exception {
        perform(get("/order/by-card/NFC-A"), plainA)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Você não tem permissão para operar pedidos"));

        perform(post("/order/close/" + orderA.getId()), plainA)
                .andExpect(status().isForbidden());

        assertNothingChanged();
    }

    // ---------- OWNER de A não alcança pedidos de B ----------

    @Test
    void ownerOfACannotSelectEstablishmentB() throws Exception {
        for (MockHttpServletRequestBuilder request : allOrderRoutesFor(
                "NFC-B", tableB.getId(), productB.getId(), orderB.getId(), itemB.getId())) {
            perform(request.header(HEADER, establishmentB.getId()), ownerA)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("MEMBERSHIP_REQUIRED"));
        }

        assertNothingChanged();
    }

    @Test
    void ownerOfACannotReachResourcesOfBFromOwnContext() throws Exception {
        // Consulta da comanda de B pelo código do cartão de B.
        perform(get("/order/by-card/NFC-B"), ownerA)
                .andExpect(status().isNotFound());

        // Fechamento e remoção de item de pedido de B.
        perform(post("/order/close/" + orderB.getId()), ownerA)
                .andExpect(status().isNotFound());
        perform(delete("/order/items/" + itemB.getId()), ownerA)
                .andExpect(status().isNotFound());

        // Abertura de comanda com cartão de B ou mesa de B.
        perform(post("/order/by-card/NFC-B")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"table\":\"" + tableA2.getId() + "\"}"), ownerA)
                .andExpect(status().isNotFound());
        perform(post("/order/by-card/NFC-A2")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"table\":\"" + tableB.getId() + "\"}"), ownerA)
                .andExpect(status().isNotFound());

        assertThat(orderB.getStatus()).isEqualTo(OrderStatusEnum.OPEN);
        assertThat(orderB.getClosedAt()).isNull();
        assertNothingChanged();
    }

    // ---------- cartão, mesa ou produto de outro estabelecimento ----------

    @Test
    void cardTableOrProductOfAnotherEstablishmentIsRejected() throws Exception {
        perform(addItems("NFC-B", tableA.getId(), productA.getId()), ownerA)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Card not found."));

        perform(addItems("NFC-A", tableB.getId(), productA.getId()), ownerA)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Table not found."));

        perform(addItems("NFC-A", tableA.getId(), productB.getId()), ownerA)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Product not found with id " + productB.getId()));

        verify(orderItemsRepository, never()).saveAll(any());
        verify(tableRepository, never()).save(any());
    }

    // ---------- recursos inativos ----------

    @Test
    void inactiveCardTableOrProductCannotBeUsed() throws Exception {
        perform(addItems("NFC-A-OFF", tableA2.getId(), productA.getId()), ownerA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CARD_INACTIVE"));

        perform(addItems("NFC-A2", tableAOff.getId(), productA.getId()), ownerA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TABLE_INACTIVE"));

        perform(addItems("NFC-A", tableA.getId(), productAOff.getId()), ownerA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRODUCT_INACTIVE"));

        perform(post("/order/by-card/NFC-A-OFF")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"table\":\"" + tableA2.getId() + "\"}"), ownerA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CARD_INACTIVE"));

        perform(post("/order/by-card/NFC-A2")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"table\":\"" + tableAOff.getId() + "\"}"), ownerA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TABLE_INACTIVE"));

        verify(orderItemsRepository, never()).saveAll(any());
        verify(orderRepository, never()).save(any());
        verify(tableRepository, never()).save(any());
    }

    // ---------- GET /establishments/user/{userId} ----------

    @Test
    void userCanOnlyQueryOwnMembership() throws Exception {
        perform(get("/establishments/user/" + waiterA.getId()), ownerA)
                .andExpect(status().isForbidden());

        perform(get("/establishments/user/" + ownerB.getId()), ownerA)
                .andExpect(status().isForbidden());

        perform(get("/establishments/user/" + ownerA.getId()), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(establishmentA.getId().toString()))
                .andExpect(jsonPath("$.name").value("Bar A"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.role").value("OWNER"));
    }

    // ---------- helpers ----------

    private List<MockHttpServletRequestBuilder> allOrderRoutesFor(
            String cardCode, UUID tableId, UUID productId, UUID orderId, UUID itemId) {
        return List.of(
                get("/order/by-card/" + cardCode),
                post("/order/by-card/" + cardCode)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"table\":\"" + tableId + "\"}"),
                addItems(cardCode, tableId, productId),
                post("/order/close/" + orderId),
                delete("/order/items/" + itemId)
        );
    }

    private void assertNothingChanged() {
        verify(orderRepository, never()).save(any());
        verify(tableRepository, never()).save(any());
        verify(orderItemsRepository, never()).saveAll(any());
        verify(orderItemsRepository, never()).delete(any());
        assertThat(orderA.getStatus()).isEqualTo(OrderStatusEnum.OPEN);
        assertThat(orderB.getStatus()).isEqualTo(OrderStatusEnum.OPEN);
        assertThat(orderA.getCard()).isSameAs(cardA);
        assertThat(orderB.getCard()).isSameAs(cardB);
    }

    private MockHttpServletRequestBuilder addItems(String cardCode, UUID tableId, UUID productId) {
        return post("/order/items")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"cardCode\":\"" + cardCode + "\",\"tableId\":\"" + tableId
                        + "\",\"items\":[{\"productId\":\"" + productId + "\",\"quantity\":1}]}");
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, UserModel as) throws Exception {
        Principal principal = new UsernamePasswordAuthenticationToken(as.getEmail(), null, List.of());
        return mockMvc.perform(request.principal(principal));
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
        when(userEstablishmentRepository.findByUser_IdAndEstablishment_Id(user.getId(), establishment.getId()))
                .thenReturn(Optional.of(link));
    }

    private CardModel card(Establishment establishment, String code, boolean active) {
        CardModel card = new CardModel();
        card.setId(UUID.randomUUID());
        card.setCardCode(code);
        card.setActive(active);
        card.setEstablishment(establishment);
        when(cardRepository.findByCardCodeAndEstablishmentId(code, establishment.getId()))
                .thenReturn(Optional.of(card));
        when(cardRepository.lockByCardCodeAndEstablishmentId(code, establishment.getId()))
                .thenReturn(Optional.of(card));
        return card;
    }

    private TableModel table(Establishment establishment, int number, boolean active) {
        TableModel table = new TableModel();
        table.setId(UUID.randomUUID());
        table.setNumber(number);
        table.setActive(active);
        table.setStatus(TableStatusEnum.OPEN);
        table.setEstablishment(establishment);
        when(tableRepository.lockByIdAndEstablishmentId(table.getId(), establishment.getId()))
                .thenReturn(Optional.of(table));
        when(tableRepository.findById(table.getId())).thenReturn(Optional.of(table));
        return table;
    }

    private ProductModel product(Establishment establishment, String name, boolean active) {
        ProductModel product = new ProductModel();
        product.setId(UUID.randomUUID());
        product.setName(name);
        product.setPrice(new BigDecimal("12.50"));
        product.setActive(active);
        product.setEstablishment(establishment);
        when(productRepository.findByIdAndEstablishmentId(product.getId(), establishment.getId()))
                .thenReturn(Optional.of(product));
        return product;
    }

    private OrderModel order(Establishment establishment, TableModel table, CardModel card) {
        OrderModel order = new OrderModel();
        order.setId(UUID.randomUUID());
        order.setStatus(OrderStatusEnum.OPEN);
        order.setTable(table);
        order.setCard(card);
        order.setEstablishment(establishment);
        when(orderRepository.findByIdAndEstablishment_Id(order.getId(), establishment.getId()))
                .thenReturn(Optional.of(order));
        when(orderRepository.lockByIdAndEstablishmentId(order.getId(), establishment.getId()))
                .thenReturn(Optional.of(order));
        when(orderRepository.findByTable_IdAndStatus(table.getId(), OrderStatusEnum.OPEN))
                .thenReturn(order);
        when(orderRepository.findFirstByCard_IdAndStatus(card.getId(), OrderStatusEnum.OPEN))
                .thenReturn(Optional.of(order));
        return order;
    }

    private OrderItemsModel item(OrderModel order, ProductModel product) {
        OrderItemsModel item = new OrderItemsModel();
        item.setId(UUID.randomUUID());
        item.setOrder(order);
        item.setProduct(product);
        item.setQuantity(2);
        item.setUnitPrice(product.getPrice());
        when(orderItemsRepository.findAllByOrder_Id(order.getId())).thenReturn(List.of(item));
        when(orderItemsRepository.findByIdAndOrder_Establishment_Id(item.getId(), order.getEstablishment().getId()))
                .thenReturn(Optional.of(item));
        return item;
    }
}
