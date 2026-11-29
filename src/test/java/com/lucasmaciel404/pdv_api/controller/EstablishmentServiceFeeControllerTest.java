package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.exception.GlobalExceptionHandler;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.service.EstablishmentServiceFeeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * /establishments/{id}/service-fee com o serviço e o AccessService reais e
 * repositórios simulados: permissões, isolamento, assinatura, validação e
 * a ordem "congelar as comandas abertas, depois mudar a configuração".
 * Aplicação aos pedidos no PostgreSQL: EstablishmentServiceFeeIntegrationTest.
 *
 * <pre>
 * A (assinatura ativa, taxa 10%): ownerA, waiterA, plainA (USER)
 * B (assinatura ativa, taxa 5%):  ownerB
 * R (assinatura cancelada → RESTRICTED, taxa 10%): ownerR
 * </pre>
 */
class EstablishmentServiceFeeControllerTest {

    private UserRepository userRepository;
    private UserEstablishmentRepository linkRepository;
    private EstablishmentRepository establishmentRepository;
    private OrderRepository orderRepository;
    private MockMvc mockMvc;

    private final Map<UUID, List<UserEstablishment>> links = new HashMap<>();

    private Establishment establishmentA;
    private Establishment establishmentB;
    private Establishment establishmentR;
    private UserModel ownerA;
    private UserModel waiterA;
    private UserModel plainA;
    private UserModel ownerB;
    private UserModel ownerR;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        linkRepository = mock(UserEstablishmentRepository.class);
        establishmentRepository = mock(EstablishmentRepository.class);
        orderRepository = mock(OrderRepository.class);

        establishmentA = establishment("10");
        establishmentB = establishment("5");
        establishmentR = establishment("10");

        EstablishmentSubscriptionRepository subscriptions = mock(EstablishmentSubscriptionRepository.class);
        when(subscriptions.findByEstablishment_Id(any())).thenReturn(Optional.of(subscription("active")));
        when(subscriptions.findByEstablishment_Id(establishmentR.getId()))
                .thenReturn(Optional.of(subscription("canceled")));

        AccessService accessService = new AccessService(userRepository, linkRepository, subscriptions,
                Clock.systemUTC());
        EstablishmentServiceFeeService service = new EstablishmentServiceFeeService(
                accessService, establishmentRepository, linkRepository, orderRepository);

        mockMvc = MockMvcBuilders.standaloneSetup(new EstablishmentServiceFeeController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        ownerA = user("owner-a@test.com");
        waiterA = user("waiter-a@test.com");
        plainA = user("plain-a@test.com");
        ownerB = user("owner-b@test.com");
        ownerR = user("owner-r@test.com");

        link(ownerA, establishmentA, UserRoleEnum.OWNER);
        link(waiterA, establishmentA, UserRoleEnum.WAITER);
        link(plainA, establishmentA, UserRoleEnum.USER);
        link(ownerB, establishmentB, UserRoleEnum.OWNER);
        link(ownerR, establishmentR, UserRoleEnum.OWNER);

        when(linkRepository.findByUser_IdAndEstablishment_Id(any(), any())).thenAnswer(inv ->
                links.getOrDefault(inv.getArgument(1, UUID.class), List.of()).stream()
                        .filter(l -> l.getUser().getId().equals(inv.getArgument(0, UUID.class)))
                        .findFirst());
        when(linkRepository.existsByUser_IdAndEstablishment_IdAndRole(any(), any(), any())).thenAnswer(inv ->
                links.getOrDefault(inv.getArgument(1, UUID.class), List.of()).stream()
                        .anyMatch(l -> l.getUser().getId().equals(inv.getArgument(0, UUID.class))
                                && l.getRole() == inv.getArgument(2, UserRoleEnum.class)));
        for (Establishment e : List.of(establishmentA, establishmentB, establishmentR)) {
            when(establishmentRepository.lockById(e.getId())).thenReturn(Optional.of(e));
        }
        when(establishmentRepository.save(any(Establishment.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    // ---------------------------------------------------------------------
    // Consulta
    // ---------------------------------------------------------------------

    @Test
    void ownerAndWaiterReadTheConfiguredPercentage() throws Exception {
        for (UserModel reader : List.of(ownerA, waiterA)) {
            perform(get(url(establishmentA)), reader)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.establishmentId").value(establishmentA.getId().toString()))
                    .andExpect(jsonPath("$.serviceFeePercentage").value(10.00));
        }
        // Consulta é permitida também em RESTRICTED.
        perform(get(url(establishmentR)), ownerR).andExpect(status().isOk());
    }

    @Test
    void readIsIsolatedByEstablishmentAndRole() throws Exception {
        perform(get(url(establishmentB)), ownerA)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));
        perform(get(url(establishmentA)), ownerB).andExpect(status().isForbidden());
        perform(get(url(establishmentA)), plainA).andExpect(status().isForbidden());
        perform(get("/establishments/" + UUID.randomUUID() + "/service-fee"), ownerA)
                .andExpect(status().isForbidden());
    }

    @Test
    void anEstablishmentWithoutAStoredPercentageReadsAsZero() throws Exception {
        establishmentA.setDefaultServiceFeePercentage(null);
        perform(get(url(establishmentA)), waiterA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.serviceFeePercentage").value(0.00));
    }

    // ---------------------------------------------------------------------
    // Alteração
    // ---------------------------------------------------------------------

    @Test
    void ownerUpdatesAfterFreezingOpenOrdersAtTheCurrentPercentage() throws Exception {
        perform(update(establishmentA, "12.5"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.establishmentId").value(establishmentA.getId().toString()))
                .andExpect(jsonPath("$.serviceFeePercentage").value(12.50));

        assertThat(establishmentA.getDefaultServiceFeePercentage()).isEqualByComparingTo("12.50");
        assertThat(establishmentA.getDefaultServiceFeePercentage().scale()).isEqualTo(2);

        InOrder order = inOrder(establishmentRepository, orderRepository);
        order.verify(establishmentRepository).lockById(establishmentA.getId());
        order.verify(orderRepository).freezeOpenOrdersServiceFee(establishmentA.getId(), new BigDecimal("10.00"));
        order.verify(establishmentRepository).save(establishmentA);

        // B não é tocado.
        assertThat(establishmentB.getDefaultServiceFeePercentage()).isEqualByComparingTo("5");
        verify(orderRepository, never()).freezeOpenOrdersServiceFee(eq(establishmentB.getId()), any());
    }

    @Test
    void zeroDisablesTheFeeAndHundredIsAccepted() throws Exception {
        perform(update(establishmentA, "0"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.serviceFeePercentage").value(0.00));
        assertThat(establishmentA.getDefaultServiceFeePercentage()).isEqualByComparingTo("0.00");

        perform(update(establishmentA, "100"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.serviceFeePercentage").value(100.00));

        // Notação científica dentro da precisão: 1e1 = 10.00.
        perform(update(establishmentA, "1e1"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.serviceFeePercentage").value(10.00));
    }

    @Test
    void sameValueIsIdempotentAndWritesNothing() throws Exception {
        perform(update(establishmentA, "10.00"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.serviceFeePercentage").value(10.00));
        verify(orderRepository, never()).freezeOpenOrdersServiceFee(any(), any());
        verify(establishmentRepository, never()).save(any());
    }

    @Test
    void waiterAndOtherEstablishmentsCannotUpdateEvenChangingTheId() throws Exception {
        perform(update(establishmentA, "20"), waiterA)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));
        perform(update(establishmentB, "20"), waiterA).andExpect(status().isForbidden());
        perform(update(establishmentB, "20"), ownerA).andExpect(status().isForbidden());
        perform(update(establishmentA, "20"), plainA).andExpect(status().isForbidden());
        perform(update(establishmentA, "20"), ownerB).andExpect(status().isForbidden());

        assertThat(establishmentA.getDefaultServiceFeePercentage()).isEqualByComparingTo("10");
        assertThat(establishmentB.getDefaultServiceFeePercentage()).isEqualByComparingTo("5");
        assertNoWrites();
        // Quem não é OWNER não chega a travar o estabelecimento.
        verify(establishmentRepository, never()).lockById(any());
    }

    @Test
    void restrictedSubscriptionBlocksTheChangeButNotTheReading() throws Exception {
        perform(update(establishmentR, "15"), ownerR)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(AccessService.CODE_SUBSCRIPTION_INACTIVE));
        assertThat(establishmentR.getDefaultServiceFeePercentage()).isEqualByComparingTo("10");
        assertNoWrites();
    }

    @Test
    void invalidPercentagesAreRejectedWithoutWriting() throws Exception {
        // Fora do intervalo ou da precisão: Bean Validation, com o campo.
        for (String value : List.of("-0.01", "-10", "100.01", "1000", "10.555", "0.001", "1e400")) {
            perform(update(establishmentA, value), ownerA)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                    .andExpect(jsonPath("$.fields[0].field").value("serviceFeePercentage"));
        }
        perform(put(url(establishmentA)).contentType(MediaType.APPLICATION_JSON).content("{}"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        perform(update(establishmentA, "null"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // Malformados, infinitos e não numéricos: corpo inválido.
        for (String value : List.of("NaN", "Infinity", "-Infinity", "\"NaN\"", "\"abc\"", "true", "[10]", "{}")) {
            perform(update(establishmentA, value), ownerA)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(org.hamcrest.Matchers.oneOf("BAD_REQUEST", "VALIDATION_ERROR")));
        }
        perform(put(url(establishmentA)).contentType(MediaType.APPLICATION_JSON).content("{\"serviceFeePercentage\":"),
                ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        assertThat(establishmentA.getDefaultServiceFeePercentage()).isEqualByComparingTo("10");
        assertNoWrites();
    }

    // ---------------------------------------------------------------------
    // Auxiliares
    // ---------------------------------------------------------------------

    private void assertNoWrites() {
        verify(orderRepository, never()).freezeOpenOrdersServiceFee(any(), any());
        verify(establishmentRepository, never()).save(any());
    }

    private static String url(Establishment e) {
        return "/establishments/" + e.getId() + "/service-fee";
    }

    private static MockHttpServletRequestBuilder update(Establishment e, String rawJsonValue) {
        return put(url(e)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"serviceFeePercentage\":" + rawJsonValue + "}");
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, UserModel as) throws Exception {
        return mockMvc.perform(request.principal(
                new UsernamePasswordAuthenticationToken(as.getEmail(), null, List.of())));
    }

    private static EstablishmentSubscription subscription(String stripeStatus) {
        EstablishmentSubscription s = new EstablishmentSubscription();
        s.setStripeStatus(stripeStatus);
        s.setStatusEventAt(Instant.parse("2026-01-01T00:00:00Z"));
        return s;
    }

    private Establishment establishment(String percentage) {
        Establishment e = new Establishment();
        e.setId(UUID.randomUUID());
        e.setName("Bar");
        e.setActive(true);
        e.setDefaultServiceFeePercentage(new BigDecimal(percentage));
        links.put(e.getId(), new ArrayList<>());
        return e;
    }

    private UserModel user(String email) {
        UserModel user = new UserModel();
        user.setId(UUID.randomUUID());
        user.setEmail(email);
        user.setName(email);
        user.setActive(true);
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
        return user;
    }

    private void link(UserModel user, Establishment establishment, UserRoleEnum role) {
        UserEstablishment link = new UserEstablishment();
        link.setId(UUID.randomUUID());
        link.setUser(user);
        link.setEstablishment(establishment);
        link.setRole(role);
        links.get(establishment.getId()).add(link);
    }
}
