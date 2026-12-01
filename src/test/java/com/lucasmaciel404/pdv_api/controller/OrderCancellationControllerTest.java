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
import com.lucasmaciel404.pdv_api.repository.CardRepository;
import com.lucasmaciel404.pdv_api.repository.OrderAuditEventRepository;
import com.lucasmaciel404.pdv_api.repository.OrderItemsRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentDeviceIncidentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.repository.ProductRepository;
import com.lucasmaciel404.pdv_api.repository.TableRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.OrderService;
import com.lucasmaciel404.pdv_api.service.crypto.DocumentCipher;
import com.lucasmaciel404.pdv_api.service.infinitepay.InfinitePayConfigService;
import com.lucasmaciel404.pdv_api.service.payment.OrderPaymentService;
import com.lucasmaciel404.pdv_api.support.TestAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * POST /order/cancel/{orderId} com OrderService e OrderPaymentService reais e
 * repositórios simulados: permissões, isolamento, estados, proteção
 * financeira, motivo e contrato JSON. Persistência, travas e corridas:
 * OrderCancellationIntegrationTest.
 */
class OrderCancellationControllerTest {

    private static final String HEADER = EstablishmentContextResolver.HEADER;

    private UserRepository userRepository;
    private UserEstablishmentRepository linkRepository;
    private OrderRepository orderRepository;
    private OrderItemsRepository itemsRepository;
    private OrderPaymentRepository paymentRepository;
    private MockMvc mockMvc;

    private final Map<UUID, List<UserEstablishment>> linksByUser = new HashMap<>();
    private final Map<UUID, OrderModel> orders = new HashMap<>();
    private final Map<UUID, List<PaymentStatusEnum>> paymentStatuses = new HashMap<>();

    private Establishment establishmentA;
    private Establishment establishmentB;
    private UserModel ownerA;
    private UserModel waiterA;
    private UserModel plainA;
    private UserModel ownerAB;
    private OrderModel openA;
    private OrderModel closedA;
    private OrderModel canceledA;
    private OrderModel openB;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        linkRepository = mock(UserEstablishmentRepository.class);
        orderRepository = mock(OrderRepository.class);
        itemsRepository = mock(OrderItemsRepository.class);
        paymentRepository = mock(OrderPaymentRepository.class);

        AccessService accessService = TestAccess.accessService(userRepository, linkRepository);
        EstablishmentContextResolver resolver = new EstablishmentContextResolver(accessService, linkRepository);
        OrderPaymentService payments = new OrderPaymentService(orderRepository, itemsRepository, paymentRepository,
                resolver, mock(OrderAuditEventRepository.class), mock(OrderPaymentDeviceIncidentRepository.class),
                mock(InfinitePayConfigService.class), new DocumentCipher("", ""), Clock.systemUTC(),
                mock(com.lucasmaciel404.pdv_api.repository.OrderPaymentRefundRepository.class));
        OrderService orderService = new OrderService(orderRepository, mock(TableRepository.class),
                mock(CardRepository.class), itemsRepository, mock(ProductRepository.class), resolver,
                accessService, payments, mock(com.lucasmaciel404.pdv_api.service.kitchen.KitchenTicketService.class));

        mockMvc = MockMvcBuilders.standaloneSetup(new OrderController(orderService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        establishmentA = establishment("Bar A");
        establishmentB = establishment("Bar B");
        ownerA = user("owner-a@test.com", "Ana");
        waiterA = user("waiter-a@test.com", "Bruno");
        plainA = user("plain-a@test.com", "Sem papel");
        ownerAB = user("owner-ab@test.com", "Dono de dois");
        UserModel ownerB = user("owner-b@test.com", "Beatriz");

        link(ownerA, establishmentA, UserRoleEnum.OWNER);
        link(waiterA, establishmentA, UserRoleEnum.WAITER);
        link(plainA, establishmentA, UserRoleEnum.USER);
        link(ownerAB, establishmentA, UserRoleEnum.OWNER);
        link(ownerAB, establishmentB, UserRoleEnum.OWNER);
        link(ownerB, establishmentB, UserRoleEnum.OWNER);
        linksByUser.forEach((id, links) -> when(linkRepository.findAllByUser_Id(id)).thenReturn(links));

        openA = order(establishmentA, OrderStatusEnum.OPEN, 3, "NFC-A");
        closedA = order(establishmentA, OrderStatusEnum.CLOSED, 4, "NFC-A2");
        closedA.setTotalAmount(new BigDecimal("27.50"));
        canceledA = order(establishmentA, OrderStatusEnum.CANCELED, 5, "NFC-A3");
        canceledA.setCanceledAt(Instant.parse("2026-11-28T15:00:00Z"));
        canceledA.setCanceledBy(ownerA);
        canceledA.setCancelReason("Mesa foi embora");
        canceledA.setSubtotalAmount(new BigDecimal("10.00"));
        canceledA.setServiceFeeAmount(new BigDecimal("1.00"));
        canceledA.setTotalAmount(new BigDecimal("11.00"));
        openB = order(establishmentB, OrderStatusEnum.OPEN, 1, "NFC-B");

        OrderItemsModel beers = new OrderItemsModel();
        beers.setId(UUID.randomUUID());
        beers.setOrder(openA);
        beers.setQuantity(2);
        beers.setUnitPrice(new BigDecimal("12.50"));
        when(itemsRepository.findAllByOrder_Id(any())).thenAnswer(inv ->
                inv.getArgument(0, UUID.class).equals(openA.getId()) ? List.of(beers) : List.of());

        when(orderRepository.lockByIdAndEstablishmentId(any(), any())).thenAnswer(inv ->
                Optional.ofNullable(orders.get(inv.getArgument(0, UUID.class)))
                        .filter(o -> o.getEstablishment().getId().equals(inv.getArgument(1, UUID.class))));
        when(orderRepository.save(any(OrderModel.class))).thenAnswer(inv -> inv.getArgument(0));
        when(paymentRepository.existsByOrder_IdAndStatusIn(any(), any())).thenAnswer(inv -> {
            Collection<?> wanted = inv.getArgument(1);
            return paymentStatuses.getOrDefault(inv.getArgument(0, UUID.class), List.of()).stream()
                    .anyMatch(wanted::contains);
        });
    }

    // ---------------------------------------------------------------------
    // Cancelamento
    // ---------------------------------------------------------------------

    @Test
    void ownerCancelsAnOpenOrderAndTheResponseCarriesTheRecord() throws Exception {
        perform(cancel(openA, "{\"reason\":\"  Cliente desistiu  \"}"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(openA.getId().toString()))
                .andExpect(jsonPath("$.status").value("CANCELED"))
                .andExpect(jsonPath("$.tableNumber").value(3))
                .andExpect(jsonPath("$.cardCode").value("NFC-A"))
                .andExpect(jsonPath("$.canceledAt").exists())
                .andExpect(jsonPath("$.canceledByUserId").value(ownerA.getId().toString()))
                .andExpect(jsonPath("$.canceledByName").value("Ana"))
                .andExpect(jsonPath("$.cancelReason").value("Cliente desistiu"))
                .andExpect(jsonPath("$.subtotalAmount").value(25.00))
                .andExpect(jsonPath("$.serviceFeeAmount").value(2.50))
                .andExpect(jsonPath("$.totalAmount").value(27.50));

        assertThat(openA.getStatus()).isEqualTo(OrderStatusEnum.CANCELED);
        assertThat(openA.getCanceledBy()).isSameAs(ownerA);
        assertThat(openA.getTotalAmount()).isEqualByComparingTo("27.50");
        verify(orderRepository).save(openA);
    }

    @Test
    void waiterCancelsWithoutBodyOrWithABlankReason() throws Exception {
        perform(post("/order/cancel/" + openA.getId()), waiterA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canceledByUserId").value(waiterA.getId().toString()))
                .andExpect(jsonPath("$.cancelReason").value(nullValue()));
        assertThat(openA.getCancelReason()).isNull();

        OrderModel another = order(establishmentA, OrderStatusEnum.OPEN, 6, "NFC-A6");
        perform(cancel(another, "{\"reason\":\"   \"}"), waiterA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelReason").value(nullValue()));
    }

    @Test
    void repeatingTheCancellationReturnsTheOriginalRecordWithoutWriting() throws Exception {
        perform(cancel(canceledA, "{\"reason\":\"outro motivo\"}"), waiterA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELED"))
                .andExpect(jsonPath("$.canceledByUserId").value(ownerA.getId().toString()))
                .andExpect(jsonPath("$.cancelReason").value("Mesa foi embora"))
                .andExpect(jsonPath("$.totalAmount").value(11.00));
        assertThat(canceledA.getCancelReason()).isEqualTo("Mesa foi embora");
        verify(orderRepository, never()).save(any());
    }

    // ---------------------------------------------------------------------
    // Estados, permissões e isolamento
    // ---------------------------------------------------------------------

    @Test
    void closedOrdersAreRejected() throws Exception {
        perform(cancel(closedA, null), ownerA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(OrderService.CODE_ORDER_CLOSED));
        assertThat(closedA.getStatus()).isEqualTo(OrderStatusEnum.CLOSED);
        verify(orderRepository, never()).save(any());
    }

    @Test
    void missingAndForeignOrdersAreNotFoundAndAnotherContextIsDenied() throws Exception {
        perform(post("/order/cancel/" + UUID.randomUUID()), ownerA)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        // Comanda de B no contexto de A.
        perform(cancel(openB, null), ownerA).andExpect(status().isNotFound());
        perform(cancel(openB, null).header(HEADER, establishmentA.getId()), ownerAB)
                .andExpect(status().isNotFound());
        // Contexto de B sem vínculo.
        perform(cancel(openB, null).header(HEADER, establishmentB.getId()), ownerA)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEMBERSHIP_REQUIRED"));
        // Vários vínculos sem header.
        perform(cancel(openB, null), ownerAB)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ESTABLISHMENT_CONTEXT_REQUIRED"));

        assertThat(openB.getStatus()).isEqualTo(OrderStatusEnum.OPEN);
        verify(orderRepository, never()).save(any());
    }

    @Test
    void aMembershipWithoutOrderRoleIsForbidden() throws Exception {
        perform(cancel(openA, null), plainA)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));
        assertThat(openA.getStatus()).isEqualTo(OrderStatusEnum.OPEN);
        verify(orderRepository, never()).lockByIdAndEstablishmentId(any(), any());
    }

    // ---------------------------------------------------------------------
    // Proteção financeira e validação
    // ---------------------------------------------------------------------

    @Test
    void confirmedOrInProgressPaymentsBlockTheCancellation() throws Exception {
        paymentStatuses.put(openA.getId(), List.of(PaymentStatusEnum.CONFIRMED));
        perform(cancel(openA, null), ownerA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(OrderPaymentService.CODE_ORDER_HAS_CONFIRMED_PAYMENTS));

        for (PaymentStatusEnum inProgress : List.of(PaymentStatusEnum.PENDING, PaymentStatusEnum.DEVICE_REPORTED)) {
            paymentStatuses.put(openA.getId(), List.of(PaymentStatusEnum.REJECTED, inProgress));
            perform(cancel(openA, null), waiterA)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value(OrderPaymentService.CODE_ORDER_HAS_PENDING_PAYMENTS));
        }

        assertThat(openA.getStatus()).isEqualTo(OrderStatusEnum.OPEN);
        verify(orderRepository, never()).save(any());
    }

    @Test
    void onlyRejectedOrCanceledAttemptsDoNotBlock() throws Exception {
        paymentStatuses.put(openA.getId(), List.of(PaymentStatusEnum.REJECTED, PaymentStatusEnum.CANCELED));
        perform(cancel(openA, null), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELED"));
    }

    @Test
    void invalidBodiesAreRejected() throws Exception {
        perform(cancel(openA, "{\"reason\":\"" + "x".repeat(256) + "\"}"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fields[0].field").value("reason"));
        perform(cancel(openA, "{\"reason\":"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        perform(post("/order/cancel/nao-e-uuid"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        assertThat(openA.getStatus()).isEqualTo(OrderStatusEnum.OPEN);
        verify(orderRepository, never()).save(any());
    }

    // ---------------------------------------------------------------------
    // Auxiliares
    // ---------------------------------------------------------------------

    private static MockHttpServletRequestBuilder cancel(OrderModel order, String body) {
        MockHttpServletRequestBuilder request = post("/order/cancel/" + order.getId());
        return body == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, UserModel as) throws Exception {
        return mockMvc.perform(request.principal(
                new UsernamePasswordAuthenticationToken(as.getEmail(), null, List.of())));
    }

    private OrderModel order(Establishment e, OrderStatusEnum status, int tableNumber, String cardCode) {
        TableModel table = new TableModel();
        table.setId(UUID.randomUUID());
        table.setNumber(tableNumber);
        table.setEstablishment(e);

        CardModel card = new CardModel();
        card.setId(UUID.randomUUID());
        card.setCardCode(cardCode);
        card.setEstablishment(e);

        OrderModel order = new OrderModel();
        order.setId(UUID.randomUUID());
        order.setStatus(status);
        order.setTable(table);
        order.setCard(card);
        order.setEstablishment(e);
        order.setCreatedAt(LocalDateTime.of(2026, 11, 29, 12, 0));
        order.setServiceFeePercentage(new BigDecimal("10.00"));
        order.setServiceFeePercentageFrozen(true);
        orders.put(order.getId(), order);
        return order;
    }

    private Establishment establishment(String name) {
        Establishment e = new Establishment();
        e.setId(UUID.randomUUID());
        e.setName(name);
        e.setActive(true);
        e.setDefaultServiceFeePercentage(BigDecimal.TEN);
        return e;
    }

    private UserModel user(String email, String name) {
        UserModel user = new UserModel();
        user.setId(UUID.randomUUID());
        user.setEmail(email);
        user.setName(name);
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
