package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.mapper.EstablishmentMapper;
import com.lucasmaciel404.pdv_api.dto.mapper.ProductMapper;
import com.lucasmaciel404.pdv_api.exception.GlobalExceptionHandler;
import com.lucasmaciel404.pdv_api.model.CardModel;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.ProductModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.CardRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.ProductRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.CardService;
import com.lucasmaciel404.pdv_api.service.EstablishmentJoinRequestService;
import com.lucasmaciel404.pdv_api.service.EstablishmentService;
import com.lucasmaciel404.pdv_api.service.MeService;
import com.lucasmaciel404.pdv_api.service.ProductService;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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
 * Contexto multiestabelecimento nas rotas legadas, com os serviços reais e
 * repositórios simulados.
 *
 * <pre>
 * Estabelecimento A: soloOwner (OWNER), dual (OWNER)
 * Estabelecimento B: ownerB (OWNER), dual (WAITER)
 * lonely: nenhum vínculo
 * </pre>
 */
class MultiEstablishmentContextTest {

    private static final String HEADER = EstablishmentContextResolver.HEADER;

    private ProductRepository productRepository;
    private CardRepository cardRepository;
    private EstablishmentRepository establishmentRepository;
    private UserEstablishmentRepository userEstablishmentRepository;
    private UserRepository userRepository;
    private MockMvc mockMvc;

    private Establishment establishmentA;
    private Establishment establishmentB;
    private UserModel soloOwner;
    private UserModel dual;
    private UserModel ownerB;
    private UserModel lonely;

    private ProductModel productA;
    private ProductModel productB;
    private CardModel cardA;
    private CardModel cardB;

    private final Map<UUID, List<UserEstablishment>> linksByUser = new java.util.HashMap<>();

    @BeforeEach
    void setUp() {
        productRepository = mock(ProductRepository.class);
        cardRepository = mock(CardRepository.class);
        establishmentRepository = mock(EstablishmentRepository.class);
        userEstablishmentRepository = mock(UserEstablishmentRepository.class);
        userRepository = mock(UserRepository.class);

        AccessService accessService = com.lucasmaciel404.pdv_api.support.TestAccess.accessService(userRepository, userEstablishmentRepository);
        EstablishmentContextResolver resolver =
                new EstablishmentContextResolver(accessService, userEstablishmentRepository);

        ProductService productService = new ProductService(
                productRepository, establishmentRepository, accessService, resolver);
        CardService cardService = new CardService(
                cardRepository, establishmentRepository, accessService, resolver,
                mock(com.lucasmaciel404.pdv_api.repository.OrderRepository.class));
        EstablishmentService establishmentService = com.lucasmaciel404.pdv_api.support.TestAccess.establishmentService(
                establishmentRepository,
                userEstablishmentRepository,
                userRepository,
                mock(EstablishmentJoinRequestService.class),
                accessService
        );
        MeService meService = new MeService(accessService, userEstablishmentRepository,
                mock(com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository.class),
                java.time.Clock.systemUTC());

        mockMvc = MockMvcBuilders.standaloneSetup(
                        new ProductsController(productService, new ProductMapper()),
                        new CardController(cardService),
                        new EstablishmentController(
                                establishmentService,
                                new EstablishmentMapper(),
                                userEstablishmentRepository
                        ),
                        new MeController(meService)
                )
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        establishmentA = establishment("Bar A");
        establishmentB = establishment("Bar B");

        soloOwner = user("solo@test.com");
        dual = user("dual@test.com");
        ownerB = user("owner-b@test.com");
        lonely = user("lonely@test.com");

        link(soloOwner, establishmentA, UserRoleEnum.OWNER);
        link(dual, establishmentA, UserRoleEnum.OWNER);
        link(dual, establishmentB, UserRoleEnum.WAITER);
        link(ownerB, establishmentB, UserRoleEnum.OWNER);

        linksByUser.forEach((userId, links) ->
                when(userEstablishmentRepository.findAllByUser_Id(userId)).thenReturn(links));

        productA = product(establishmentA, "Cerveja A");
        productB = product(establishmentB, "Cerveja B");
        cardA = card(establishmentA, "NFC-A");
        cardB = card(establishmentB, "NFC-B");
    }

    // ---------- usuário com um único estabelecimento: funciona sem header ----------

    @Test
    void singleMembershipWorksWithoutHeader() throws Exception {
        perform(get("/products"), soloOwner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].name").value("Cerveja A"))
                .andExpect(jsonPath("$[0].establishmentId").value(establishmentA.getId().toString()));

        perform(get("/card"), soloOwner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].cardCode").value("NFC-A"));

        perform(get("/establishments/user/" + soloOwner.getId()), soloOwner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(establishmentA.getId().toString()))
                .andExpect(jsonPath("$.role").value("OWNER"));
    }

    // ---------- vários estabelecimentos: o contexto é obrigatório ----------

    @Test
    void severalMembershipsWithoutHeaderRequireContext() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                get("/products"),
                get("/products/" + productA.getId()),
                delete("/products/" + productA.getId()),
                get("/card"),
                delete("/card/" + cardA.getId()),
                get("/establishments/user/" + dual.getId())
        )) {
            perform(request, dual)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ESTABLISHMENT_CONTEXT_REQUIRED"));
        }

        // Nenhuma consulta de dados foi feita com um estabelecimento "escolhido".
        verify(productRepository, never()).findByEstablishmentId(any());
        verify(productRepository, never()).findByIdAndEstablishmentId(any(), any());
        verify(cardRepository, never()).findByEstablishmentId(any());
        verify(cardRepository, never()).findByIdAndEstablishmentId(any(), any());
        verify(productRepository, never()).save(any());
        verify(cardRepository, never()).save(any());
    }

    @Test
    void headerSelectsTheEstablishmentAndLimitsTheData() throws Exception {
        perform(get("/products").header(HEADER, establishmentA.getId()), dual)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].name").value("Cerveja A"));

        perform(get("/products").header(HEADER, establishmentB.getId()), dual)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].name").value("Cerveja B"));

        perform(get("/card").header(HEADER, establishmentA.getId()), dual)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].cardCode").value("NFC-A"));

        perform(get("/establishments/user/" + dual.getId()).header(HEADER, establishmentB.getId()), dual)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(establishmentB.getId().toString()))
                .andExpect(jsonPath("$.role").value("WAITER"));
    }

    @Test
    void productFromAnotherEstablishmentIsNotFoundInSelectedContext() throws Exception {
        perform(get("/products/" + productB.getId()).header(HEADER, establishmentA.getId()), dual)
                .andExpect(status().isNotFound());

        perform(get("/products/" + productB.getId()).header(HEADER, establishmentB.getId()), dual)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Cerveja B"));
    }

    @Test
    void malformedHeaderIsBadRequest() throws Exception {
        perform(get("/products").header(HEADER, "abc"), dual)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ESTABLISHMENT_ID"));
    }

    // ---------- OWNER de A não acessa B ----------

    @Test
    void ownerOfACannotReadOrChangeEstablishmentB() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                get("/products").header(HEADER, establishmentB.getId()),
                get("/products/" + productB.getId()).header(HEADER, establishmentB.getId()),
                delete("/products/" + productB.getId()).header(HEADER, establishmentB.getId()),
                get("/card").header(HEADER, establishmentB.getId()),
                delete("/card/" + cardB.getId()).header(HEADER, establishmentB.getId())
        )) {
            perform(request, soloOwner)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("MEMBERSHIP_REQUIRED"));
        }

        // Rotas que recebem o estabelecimento no corpo também validam o vínculo.
        perform(post("/products")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Invasor\",\"price\":10,\"establishment\":\""
                        + establishmentB.getId() + "\"}"), soloOwner)
                .andExpect(status().isForbidden());

        perform(post("/card")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"cardId\":\"NFC-X\",\"active\":true,\"estabilishment\":\""
                        + establishmentB.getId() + "\"}"), soloOwner)
                .andExpect(status().isForbidden());

        verify(productRepository, never()).findByEstablishmentId(eq(establishmentB.getId()));
        verify(cardRepository, never()).findByEstablishmentId(eq(establishmentB.getId()));
        verify(productRepository, never()).save(any());
        verify(cardRepository, never()).save(any());
        assertThat(productB.getActive()).isTrue();
        assertThat(cardB.getActive()).isTrue();
    }

    // ---------- mesmo usuário, papéis diferentes ----------

    @Test
    void waiterInBDoesNotGetOwnerPermissionsWhileOwnerInA() throws Exception {
        // WAITER em B: lê produtos, mas não gerencia nada.
        perform(get("/products").header(HEADER, establishmentB.getId()), dual)
                .andExpect(status().isOk());

        perform(delete("/products/" + productB.getId()).header(HEADER, establishmentB.getId()), dual)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Somente o proprietário pode desativar produtos"));

        perform(get("/card").header(HEADER, establishmentB.getId()), dual)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Somente o proprietário pode consultar cartões"));

        perform(delete("/card/" + cardB.getId()).header(HEADER, establishmentB.getId()), dual)
                .andExpect(status().isForbidden());

        perform(post("/products")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Novo\",\"price\":10,\"establishment\":\""
                        + establishmentB.getId() + "\"}"), dual)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Somente o proprietário pode alterar produtos"));

        verify(productRepository, never()).save(any());
        verify(cardRepository, never()).save(any());
        assertThat(productB.getActive()).isTrue();
        assertThat(cardB.getActive()).isTrue();

        // OWNER em A: o mesmo usuário gerencia A normalmente.
        when(productRepository.save(any(ProductModel.class))).thenAnswer(i -> i.getArgument(0));
        when(cardRepository.save(any(CardModel.class))).thenAnswer(i -> i.getArgument(0));

        perform(delete("/products/" + productA.getId()).header(HEADER, establishmentA.getId()), dual)
                .andExpect(status().isNoContent());
        perform(delete("/card/" + cardA.getId()).header(HEADER, establishmentA.getId()), dual)
                .andExpect(status().isNoContent());

        assertThat(productA.getActive()).isFalse();
        assertThat(cardA.getActive()).isFalse();
        assertThat(productB.getActive()).isTrue();
        assertThat(cardB.getActive()).isTrue();
    }

    // ---------- GET /me ----------

    @Test
    void meReturnsEveryMembershipWithItsRole() throws Exception {
        perform(get("/me"), dual)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(dual.getId().toString()))
                .andExpect(jsonPath("$.email").value("dual@test.com"))
                .andExpect(jsonPath("$.establishments", hasSize(2)))
                .andExpect(jsonPath("$.establishments[0].establishmentId").value(establishmentA.getId().toString()))
                .andExpect(jsonPath("$.establishments[0].establishmentName").value("Bar A"))
                .andExpect(jsonPath("$.establishments[0].role").value("OWNER"))
                .andExpect(jsonPath("$.establishments[1].establishmentId").value(establishmentB.getId().toString()))
                .andExpect(jsonPath("$.establishments[1].establishmentName").value("Bar B"))
                .andExpect(jsonPath("$.establishments[1].role").value("WAITER"));

        perform(get("/me"), soloOwner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.establishments", hasSize(1)))
                .andExpect(jsonPath("$.establishments[*].role", containsInAnyOrder("OWNER")));

        perform(get("/me"), lonely)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.establishments", hasSize(0)));
    }

    @Test
    void meDoesNotExposeSensitiveFields() throws Exception {
        perform(get("/me"), dual)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.stripeCustomerId").doesNotExist());
    }

    // ---------- helpers ----------

    private ResultActions perform(MockHttpServletRequestBuilder request, UserModel as) throws Exception {
        Principal principal = new UsernamePasswordAuthenticationToken(as.getEmail(), null, List.of());
        return mockMvc.perform(request.principal(principal));
    }

    private Establishment establishment(String name) {
        Establishment e = new Establishment();
        e.setId(UUID.randomUUID());
        e.setName(name);
        e.setActive(true);
        when(establishmentRepository.findById(e.getId())).thenReturn(Optional.of(e));
        return e;
    }

    private UserModel user(String email) {
        UserModel user = new UserModel();
        user.setId(UUID.randomUUID());
        user.setEmail(email);
        user.setName(email);
        user.setPassword("hash-que-nao-deve-vazar");
        user.setStripeCustomerId("cus_test");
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

    private ProductModel product(Establishment establishment, String name) {
        ProductModel product = new ProductModel();
        product.setId(UUID.randomUUID());
        product.setName(name);
        product.setPrice(new BigDecimal("12.50"));
        product.setActive(true);
        product.setEstablishment(establishment);
        when(productRepository.findByEstablishmentId(establishment.getId())).thenReturn(List.of(product));
        when(productRepository.findByIdAndEstablishmentId(product.getId(), establishment.getId()))
                .thenReturn(Optional.of(product));
        return product;
    }

    private CardModel card(Establishment establishment, String code) {
        CardModel card = new CardModel();
        card.setId(UUID.randomUUID());
        card.setCardCode(code);
        card.setActive(true);
        card.setEstablishment(establishment);
        when(cardRepository.findByEstablishmentId(establishment.getId())).thenReturn(List.of(card));
        when(cardRepository.findByIdAndEstablishmentId(card.getId(), establishment.getId()))
                .thenReturn(Optional.of(card));
        return card;
    }
}
