package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentMethodEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.RefundStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.exception.GlobalExceptionHandler;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.OrderPaymentModel;
import com.lucasmaciel404.pdv_api.model.OrderPaymentRefundModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRefundRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.payment.OrderRefundService;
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
import java.util.ArrayList;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Rotas de estorno com o OrderRefundService real e repositórios simulados
 * que guardam os estornos em memória: permissões, isolamento, validação,
 * idempotência, transições e o contrato JSON (estorno pendente nunca aparece
 * como dinheiro devolvido). Somas, travas e corridas no PostgreSQL:
 * OrderRefundIntegrationTest.
 */
class OrderRefundControllerTest {

    private static final String HEADER = EstablishmentContextResolver.HEADER;

    private UserRepository userRepository;
    private UserEstablishmentRepository linkRepository;
    private OrderRepository orderRepository;
    private OrderPaymentRepository paymentRepository;
    private OrderPaymentRefundRepository refundRepository;
    private MockMvc mockMvc;

    private final Map<UUID, List<UserEstablishment>> linksByUser = new HashMap<>();
    private final Map<UUID, OrderModel> orders = new HashMap<>();
    private final Map<UUID, OrderPaymentModel> payments = new HashMap<>();
    private final List<OrderPaymentRefundModel> refunds = new ArrayList<>();

    private Establishment establishmentA;
    private Establishment establishmentB;
    private UserModel ownerA;
    private UserModel waiterA;
    private OrderModel closedA;
    private OrderPaymentModel cashA;
    private OrderPaymentModel tapA;
    private OrderModel closedB;
    private OrderPaymentModel cashB;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        linkRepository = mock(UserEstablishmentRepository.class);
        orderRepository = mock(OrderRepository.class);
        paymentRepository = mock(OrderPaymentRepository.class);
        refundRepository = mock(OrderPaymentRefundRepository.class);

        AccessService accessService = TestAccess.accessService(userRepository, linkRepository);
        EstablishmentContextResolver resolver = new EstablishmentContextResolver(accessService, linkRepository);
        OrderRefundService service = new OrderRefundService(orderRepository, paymentRepository, refundRepository,
                resolver, Clock.systemUTC());

        mockMvc = MockMvcBuilders.standaloneSetup(new OrderRefundController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        establishmentA = establishment();
        establishmentB = establishment();
        ownerA = user("owner-a@test.com", "Ana");
        waiterA = user("waiter-a@test.com", "Bruno");
        UserModel ownerB = user("owner-b@test.com", "Beatriz");
        link(ownerA, establishmentA, UserRoleEnum.OWNER);
        link(waiterA, establishmentA, UserRoleEnum.WAITER);
        link(ownerB, establishmentB, UserRoleEnum.OWNER);
        linksByUser.forEach((id, links) -> when(linkRepository.findAllByUser_Id(id)).thenReturn(links));

        closedA = order(establishmentA);
        cashA = payment(closedA, PaymentMethodEnum.CASH, "20.00");
        tapA = payment(closedA, PaymentMethodEnum.INFINITEPAY_TAP, "7.50");
        closedB = order(establishmentB);
        cashB = payment(closedB, PaymentMethodEnum.CASH, "27.50");

        when(orderRepository.lockByIdAndEstablishmentId(any(), any())).thenAnswer(inv ->
                Optional.ofNullable(orders.get(inv.getArgument(0, UUID.class)))
                        .filter(o -> o.getEstablishment().getId().equals(inv.getArgument(1, UUID.class))));
        when(orderRepository.findByIdAndEstablishment_Id(any(), any())).thenAnswer(inv ->
                Optional.ofNullable(orders.get(inv.getArgument(0, UUID.class)))
                        .filter(o -> o.getEstablishment().getId().equals(inv.getArgument(1, UUID.class))));
        when(paymentRepository.findByIdAndOrder_Id(any(), any())).thenAnswer(inv ->
                Optional.ofNullable(payments.get(inv.getArgument(0, UUID.class)))
                        .filter(p -> p.getOrder().getId().equals(inv.getArgument(1, UUID.class))));

        when(refundRepository.save(any(OrderPaymentRefundModel.class))).thenAnswer(inv -> {
            OrderPaymentRefundModel r = inv.getArgument(0);
            if (r.getId() == null) {
                r.setId(UUID.randomUUID());
                refunds.add(r);
            }
            return r;
        });
        when(refundRepository.findByIdAndOrder_Id(any(), any())).thenAnswer(inv -> refunds.stream()
                .filter(r -> r.getId().equals(inv.getArgument(0)) && r.getOrder().getId().equals(inv.getArgument(1)))
                .findFirst());
        when(refundRepository.findByEstablishment_IdAndClientRequestId(any(), any())).thenAnswer(inv -> refunds.stream()
                .filter(r -> inv.getArgument(1) != null && inv.getArgument(1).equals(r.getClientRequestId())
                        && r.getEstablishment().getId().equals(inv.getArgument(0)))
                .findFirst());
        when(refundRepository.existsByPayment_IdAndStatus(any(), any())).thenAnswer(inv -> refunds.stream()
                .anyMatch(r -> r.getPayment().getId().equals(inv.getArgument(0)) && r.getStatus() == inv.getArgument(1)));
        when(refundRepository.sumByPaymentAndStatus(any(), any())).thenAnswer(inv -> refunds.stream()
                .filter(r -> r.getPayment().getId().equals(inv.getArgument(0)) && r.getStatus() == inv.getArgument(1))
                .map(OrderPaymentRefundModel::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        when(refundRepository.findAllByOrder_IdOrderByRequestedAtAsc(any())).thenAnswer(inv -> refunds.stream()
                .filter(r -> r.getOrder().getId().equals(inv.getArgument(0))).toList());
        when(refundRepository.findAllByPayment_IdOrderByRequestedAtAsc(any())).thenAnswer(inv -> refunds.stream()
                .filter(r -> r.getPayment().getId().equals(inv.getArgument(0))).toList());
    }

    // ---------------------------------------------------------------------
    // Solicitação
    // ---------------------------------------------------------------------

    @Test
    void ownerRequestsARefundThatIsPendingAndNotMoneyReturned() throws Exception {
        perform(request(closedA, cashA, "{\"amount\":5.00,\"reason\":\"Cobrança em dobro\"}"), ownerA)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderId").value(closedA.getId().toString()))
                .andExpect(jsonPath("$.paymentId").value(cashA.getId().toString()))
                .andExpect(jsonPath("$.paymentMethod").value("CASH"))
                .andExpect(jsonPath("$.amount").value(5.00))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.reason").value("Cobrança em dobro"))
                .andExpect(jsonPath("$.requiresExternalConfirmation").value(true))
                .andExpect(jsonPath("$.settlementMode").value(OrderRefundService.SETTLEMENT_CASH))
                .andExpect(jsonPath("$.moneyReturned").value(false))
                .andExpect(jsonPath("$.requestedByUserId").value(ownerA.getId().toString()))
                .andExpect(jsonPath("$.confirmedAt").value(nullValue()));

        // O pagamento original não é tocado.
        assertThat(cashA.getAmount()).isEqualByComparingTo("20.00");
        assertThat(cashA.getStatus()).isEqualTo(PaymentStatusEnum.CONFIRMED);
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void aTapRefundMustBeMadeInTheInfinitePayAppAndAmountDefaultsToTheRefundableValue() throws Exception {
        perform(request(tapA, "{\"reason\":\"Cliente devolveu o produto\"}"), ownerA)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentMethod").value("INFINITEPAY_TAP"))
                .andExpect(jsonPath("$.settlementMode").value(OrderRefundService.SETTLEMENT_INFINITEPAY))
                .andExpect(jsonPath("$.requiresExternalConfirmation").value(true))
                .andExpect(jsonPath("$.amount").value(7.50));
    }

    @Test
    void repeatingTheSameClientRequestIdReturnsTheSameRefundAndReusingItIsRejected() throws Exception {
        UUID key = UUID.randomUUID();
        String body = "{\"amount\":5.00,\"reason\":\"x\",\"clientRequestId\":\"" + key + "\"}";
        String first = perform(request(closedA, cashA, body), ownerA)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = com.jayway.jsonpath.JsonPath.read(first, "$.id");

        perform(request(closedA, cashA, body), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));
        perform(request(closedA, cashA, "{\"amount\":6.00,\"reason\":\"x\",\"clientRequestId\":\"" + key + "\"}"),
                ownerA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertThat(refunds).hasSize(1);
    }

    // ---------------------------------------------------------------------
    // Permissões e isolamento
    // ---------------------------------------------------------------------

    @Test
    void waiterCannotRequestConfirmOrListRefunds() throws Exception {
        perform(request(closedA, cashA, "{\"reason\":\"x\"}"), waiterA)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));
        OrderPaymentRefundModel pending = existingRefund(cashA, "5.00");
        perform(post("/order/" + closedA.getId() + "/refunds/" + pending.getId() + "/confirm"), waiterA)
                .andExpect(status().isForbidden());
        perform(post("/order/" + closedA.getId() + "/refunds/" + pending.getId() + "/cancel"), waiterA)
                .andExpect(status().isForbidden());
        perform(get("/order/" + closedA.getId() + "/refunds"), waiterA).andExpect(status().isForbidden());
        perform(get("/order/" + closedA.getId() + "/payments/" + cashA.getId() + "/refunds"), waiterA)
                .andExpect(status().isForbidden());

        assertThat(pending.getStatus()).isEqualTo(RefundStatusEnum.PENDING);
        assertThat(refunds).hasSize(1);
    }

    @Test
    void anotherEstablishmentsOrdersAndPaymentsAreUnreachable() throws Exception {
        perform(request(closedB, cashB, "{\"reason\":\"x\"}"), ownerA)
                .andExpect(status().isNotFound());
        perform(request(closedB, cashB, "{\"reason\":\"x\"}").header(HEADER, establishmentB.getId()), ownerA)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEMBERSHIP_REQUIRED"));
        // Pagamento de B informado numa comanda de A.
        perform(request(closedA, cashB, "{\"reason\":\"x\"}"), ownerA).andExpect(status().isNotFound());
        perform(get("/order/" + closedB.getId() + "/refunds"), ownerA).andExpect(status().isNotFound());
        assertThat(refunds).isEmpty();
    }

    // ---------------------------------------------------------------------
    // Validação
    // ---------------------------------------------------------------------

    @Test
    void invalidRequestsAreRejectedWithoutCreatingAnything() throws Exception {
        for (String body : List.of(
                "{\"amount\":0,\"reason\":\"x\"}",
                "{\"amount\":-1,\"reason\":\"x\"}",
                "{\"amount\":1.001,\"reason\":\"x\"}",
                "{\"amount\":1}",
                "{\"amount\":1,\"reason\":\"   \"}")) {
            perform(request(closedA, cashA, body), ownerA)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        perform(request(closedA, cashA, "{\"amount\":\"abc\",\"reason\":\"x\"}"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        OrderPaymentRefundModel pending = existingRefund(cashA, "5.00");
        perform(post("/order/" + closedA.getId() + "/refunds/" + pending.getId() + "/fail")
                .contentType(MediaType.APPLICATION_JSON).content("{}"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(refunds).hasSize(1);
        assertThat(pending.getStatus()).isEqualTo(RefundStatusEnum.PENDING);
    }

    // ---------------------------------------------------------------------
    // Transições
    // ---------------------------------------------------------------------

    @Test
    void confirmingMarksTheMoneyAsReturnedOnceAndClosesTheRefund() throws Exception {
        OrderPaymentRefundModel pending = existingRefund(cashA, "5.00");
        String confirm = "/order/" + closedA.getId() + "/refunds/" + pending.getId() + "/confirm";

        perform(post(confirm).contentType(MediaType.APPLICATION_JSON)
                .content("{\"providerReference\":\"  ref-123  \"}"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.moneyReturned").value(true))
                .andExpect(jsonPath("$.confirmedByUserId").value(ownerA.getId().toString()))
                .andExpect(jsonPath("$.providerReference").value("ref-123"));

        // Repetir: mesmo estado.
        perform(post(confirm), ownerA).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CONFIRMED"));
        // Já encerrado: não pode falhar nem ser cancelado.
        perform(post("/order/" + closedA.getId() + "/refunds/" + pending.getId() + "/fail")
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"x\"}"), ownerA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(OrderRefundService.CODE_REFUND_NOT_PENDING));
        perform(post("/order/" + closedA.getId() + "/refunds/" + pending.getId() + "/cancel"), ownerA)
                .andExpect(status().isConflict());
    }

    @Test
    void failingOrCancelingReleasesTheRequestWithoutReturningMoney() throws Exception {
        OrderPaymentRefundModel failed = existingRefund(cashA, "5.00");
        perform(post("/order/" + closedA.getId() + "/refunds/" + failed.getId() + "/fail")
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Cliente não compareceu\"}"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.moneyReturned").value(false))
                .andExpect(jsonPath("$.failureReason").value("Cliente não compareceu"))
                .andExpect(jsonPath("$.resolvedByName").value("Ana"));

        OrderPaymentRefundModel canceled = existingRefund(cashA, "5.00");
        perform(post("/order/" + closedA.getId() + "/refunds/" + canceled.getId() + "/cancel"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELED"))
                .andExpect(jsonPath("$.moneyReturned").value(false));
        perform(post("/order/" + closedA.getId() + "/refunds/" + canceled.getId() + "/confirm"), ownerA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(OrderRefundService.CODE_REFUND_NOT_PENDING));

        perform(post("/order/" + closedA.getId() + "/refunds/" + UUID.randomUUID() + "/confirm"), ownerA)
                .andExpect(status().isNotFound());
    }

    @Test
    void ownerListsRefundsByOrderAndByPayment() throws Exception {
        existingRefund(cashA, "5.00").setStatus(RefundStatusEnum.CONFIRMED);
        existingRefund(tapA, "2.00");

        perform(get("/order/" + closedA.getId() + "/refunds"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
        perform(get("/order/" + closedA.getId() + "/payments/" + tapA.getId() + "/refunds"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].paymentMethod").value("INFINITEPAY_TAP"));
    }

    // ---------------------------------------------------------------------
    // Auxiliares
    // ---------------------------------------------------------------------

    private static MockHttpServletRequestBuilder request(OrderModel order, OrderPaymentModel payment, String body) {
        return post("/order/" + order.getId() + "/payments/" + payment.getId() + "/refunds")
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MockHttpServletRequestBuilder request(OrderPaymentModel payment, String body) {
        return request(payment.getOrder(), payment, body);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, UserModel as) throws Exception {
        return mockMvc.perform(request.principal(
                new UsernamePasswordAuthenticationToken(as.getEmail(), null, List.of())));
    }

    private OrderPaymentRefundModel existingRefund(OrderPaymentModel payment, String amount) {
        OrderPaymentRefundModel r = new OrderPaymentRefundModel();
        r.setId(UUID.randomUUID());
        r.setEstablishment(payment.getEstablishment());
        r.setOrder(payment.getOrder());
        r.setPayment(payment);
        r.setPaymentMethod(payment.getMethod());
        r.setAmount(new BigDecimal(amount));
        r.setStatus(RefundStatusEnum.PENDING);
        r.setReason("teste");
        r.setRequestedAt(java.time.Instant.now());
        r.setRequestedBy(ownerA);
        refunds.add(r);
        return r;
    }

    private OrderModel order(Establishment e) {
        OrderModel order = new OrderModel();
        order.setId(UUID.randomUUID());
        order.setStatus(OrderStatusEnum.CLOSED);
        order.setEstablishment(e);
        order.setTotalAmount(new BigDecimal("27.50"));
        orders.put(order.getId(), order);
        return order;
    }

    private OrderPaymentModel payment(OrderModel order, PaymentMethodEnum method, String amount) {
        OrderPaymentModel p = new OrderPaymentModel();
        p.setId(UUID.randomUUID());
        p.setOrder(order);
        p.setEstablishment(order.getEstablishment());
        p.setMethod(method);
        p.setStatus(PaymentStatusEnum.CONFIRMED);
        p.setAmount(new BigDecimal(amount));
        payments.put(p.getId(), p);
        return p;
    }

    private Establishment establishment() {
        Establishment e = new Establishment();
        e.setId(UUID.randomUUID());
        e.setName("Bar");
        e.setActive(true);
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
