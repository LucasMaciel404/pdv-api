package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.mapper.EstablishmentMapper;
import com.lucasmaciel404.pdv_api.exception.GlobalExceptionHandler;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.service.EstablishmentJoinRequestService;
import com.lucasmaciel404.pdv_api.service.EstablishmentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.security.Principal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Exercita o controller com o serviço real e repositórios simulados, para
 * garantir que a escalada de privilégio em /establishments foi fechada e que
 * o fluxo atual de criação do Mobile continua funcionando.
 */
class EstablishmentControllerAuthorizationTest {

    private EstablishmentRepository establishmentRepository;
    private UserEstablishmentRepository userEstablishmentRepository;
    private UserRepository userRepository;
    private EstablishmentJoinRequestService joinRequestService;
    private final com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository pendingSubscriptions =
            mock(com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository.class);
    private MockMvc mockMvc;

    private final UUID establishmentId = UUID.randomUUID();
    private Establishment establishment;
    private UserModel owner;
    private UserModel waiter;
    private UserModel outsider;
    private UserModel candidate;

    // Segundo estabelecimento, para os cenários multiestabelecimento.
    private final UUID establishmentBId = UUID.randomUUID();
    private Establishment establishmentB;
    private UserModel ownerB;

    @BeforeEach
    void setUp() {
        establishmentRepository = mock(EstablishmentRepository.class);
        userEstablishmentRepository = mock(UserEstablishmentRepository.class);
        userRepository = mock(UserRepository.class);
        joinRequestService = mock(EstablishmentJoinRequestService.class);

        AccessService accessService =
                com.lucasmaciel404.pdv_api.support.TestAccess.accessService(userRepository, userEstablishmentRepository);

        EstablishmentService service = com.lucasmaciel404.pdv_api.support.TestAccess.establishmentService(
                establishmentRepository,
                userEstablishmentRepository,
                userRepository,
                joinRequestService,
                accessService,
                pendingSubscriptions
        );

        EstablishmentController controller = new EstablishmentController(
                service,
                new EstablishmentMapper(),
                userEstablishmentRepository
        );

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        establishment = new Establishment();
        establishment.setId(establishmentId);
        establishment.setName("Bar do Teste");
        establishment.setActive(true);
        when(establishmentRepository.findById(establishmentId))
                .thenReturn(Optional.of(establishment));

        owner = user("owner@test.com");
        waiter = user("waiter@test.com");
        outsider = user("outsider@test.com");
        candidate = user("candidate@test.com");

        linkExisting(owner, UserRoleEnum.OWNER);
        linkExisting(waiter, UserRoleEnum.WAITER);
        when(userEstablishmentRepository.findByUser_IdAndEstablishment_Id(outsider.getId(), establishmentId))
                .thenReturn(Optional.empty());
        when(userEstablishmentRepository.findByUser_IdAndEstablishment_Id(candidate.getId(), establishmentId))
                .thenReturn(Optional.empty());

        // Estabelecimento B com o seu próprio OWNER. O OWNER de A (owner) não
        // tem vínculo com B, e o OWNER de B não tem vínculo com A.
        establishmentB = new Establishment();
        establishmentB.setId(establishmentBId);
        establishmentB.setName("Bar B");
        establishmentB.setActive(true);
        when(establishmentRepository.findById(establishmentBId))
                .thenReturn(Optional.of(establishmentB));

        ownerB = user("owner-b@test.com");
        linkExisting(ownerB, establishmentB, UserRoleEnum.OWNER);
        when(userEstablishmentRepository.findByUser_IdAndEstablishment_Id(owner.getId(), establishmentBId))
                .thenReturn(Optional.empty());
        when(userEstablishmentRepository.findByUser_IdAndEstablishment_Id(ownerB.getId(), establishmentId))
                .thenReturn(Optional.empty());
        when(userEstablishmentRepository.findByUser_IdAndEstablishment_Id(candidate.getId(), establishmentBId))
                .thenReturn(Optional.empty());
    }

    // ---------- escalada de privilégio: POST /establishments/{id} ----------

    @Test
    void outsiderCannotMakeHimselfOwner() throws Exception {
        perform(addUser(outsider.getId(), "OWNER"), outsider)
                .andExpect(status().isForbidden());

        verify(userEstablishmentRepository, never()).save(any());
    }

    @Test
    void outsiderCannotAddWaiter() throws Exception {
        when(joinRequestService.hasAcceptedRequest(establishmentId, candidate.getId()))
                .thenReturn(true);

        perform(addUser(candidate.getId(), "WAITER"), outsider)
                .andExpect(status().isForbidden());

        verify(userEstablishmentRepository, never()).save(any());
    }

    @Test
    void waiterCannotPromoteHimselfToOwner() throws Exception {
        perform(addUser(waiter.getId(), "OWNER"), waiter)
                .andExpect(status().isForbidden());

        verify(userEstablishmentRepository, never()).save(any());
    }

    @Test
    void waiterCannotAddAnotherWaiter() throws Exception {
        when(joinRequestService.hasAcceptedRequest(establishmentId, candidate.getId()))
                .thenReturn(true);

        perform(addUser(candidate.getId(), "WAITER"), waiter)
                .andExpect(status().isForbidden());

        verify(userEstablishmentRepository, never()).save(any());
    }

    @Test
    void ownerCannotGrantOwnerToAnotherUser() throws Exception {
        perform(addUser(candidate.getId(), "OWNER"), owner)
                .andExpect(status().isForbidden());

        verify(userEstablishmentRepository, never()).save(any());
    }

    @Test
    void ownerCannotAssignGenericUserRole() throws Exception {
        perform(addUser(candidate.getId(), "USER"), owner)
                .andExpect(status().isBadRequest());

        verify(userEstablishmentRepository, never()).save(any());
    }

    @Test
    void invalidRoleIsBadRequest() throws Exception {
        perform(addUser(candidate.getId(), "ADMIN"), owner)
                .andExpect(status().isBadRequest());
    }

    @Test
    void ownerConfirmingOwnLinkIsIdempotent() throws Exception {
        perform(addUser(owner.getId(), "OWNER"), owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(owner.getId().toString()))
                .andExpect(jsonPath("$.establishmentId").value(establishmentId.toString()))
                .andExpect(jsonPath("$.role").value("OWNER"));

        verify(userEstablishmentRepository, never()).save(any());
    }

    // ---------- inclusão de WAITER ----------

    @Test
    void ownerAddsWaiterWithAcceptedRequest() throws Exception {
        when(joinRequestService.hasAcceptedRequest(establishmentId, candidate.getId()))
                .thenReturn(true);
        when(userEstablishmentRepository.save(any(UserEstablishment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        perform(addUser(candidate.getId(), "WAITER"), owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("WAITER"));

        ArgumentCaptor<UserEstablishment> saved = ArgumentCaptor.forClass(UserEstablishment.class);
        verify(userEstablishmentRepository).save(saved.capture());
        assertThat(saved.getValue().getUser()).isSameAs(candidate);
        assertThat(saved.getValue().getEstablishment().getId()).isEqualTo(establishmentId);
        assertThat(saved.getValue().getRole()).isEqualTo(UserRoleEnum.WAITER);
    }

    @Test
    void waiterRequiresAcceptedJoinRequest() throws Exception {
        when(joinRequestService.hasAcceptedRequest(establishmentId, candidate.getId()))
                .thenReturn(false);

        perform(addUser(candidate.getId(), "WAITER"), owner)
                .andExpect(status().isConflict());

        verify(userEstablishmentRepository, never()).save(any());
    }

    @Test
    void addingAnExistingWaiterIsIdempotent() throws Exception {
        // O aceite da solicitação já cria o vínculo WAITER; a chamada seguinte
        // do Mobile para esta rota confirma o vínculo sem duplicar.
        when(joinRequestService.hasAcceptedRequest(establishmentId, waiter.getId()))
                .thenReturn(true);

        perform(addUser(waiter.getId(), "WAITER"), owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(waiter.getId().toString()))
                .andExpect(jsonPath("$.role").value("WAITER"));

        verify(userEstablishmentRepository, never()).save(any());
    }

    @Test
    void userWithAnotherRoleCannotBeAddedAsWaiter() throws Exception {
        when(joinRequestService.hasAcceptedRequest(establishmentId, owner.getId()))
                .thenReturn(true);

        perform(addUser(owner.getId(), "WAITER"), owner)
                .andExpect(status().isConflict());

        verify(userEstablishmentRepository, never()).save(any());
    }

    // ---------- PUT / DELETE /establishments/{id} ----------

    @Test
    void outsiderAndWaiterCannotUpdateOrDeactivate() throws Exception {
        for (UserModel intruder : List.of(outsider, waiter)) {
            perform(put("/establishments/" + establishmentId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"Invadido\",\"active\":false}"), intruder)
                    .andExpect(status().isForbidden());

            perform(delete("/establishments/" + establishmentId), intruder)
                    .andExpect(status().isForbidden());
        }

        verify(establishmentRepository, never()).save(any());
        assertThat(establishment.getName()).isEqualTo("Bar do Teste");
        assertThat(establishment.getActive()).isTrue();
    }

    @Test
    void ownerCanUpdateAndDeactivate() throws Exception {
        when(establishmentRepository.save(any(Establishment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        perform(put("/establishments/" + establishmentId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Novo Nome\",\"active\":true}"), owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Novo Nome"));

        perform(delete("/establishments/" + establishmentId), owner)
                .andExpect(status().isNoContent());

        assertThat(establishment.getActive()).isFalse();
    }

    // ---------- POST /establishments (fluxo atual do Mobile) ----------

    @Test
    void createLinksOwnerInSameCallAndSecondMobileCallIsIdempotent() throws Exception {
        UserModel creator = user("creator@test.com");
        // Assinatura pendente ativa (o indicador antigo do usuário não conta mais).
        when(pendingSubscriptions.findByOwnerUser_IdAndEstablishmentIsNull(creator.getId()))
                .thenReturn(List.of(com.lucasmaciel404.pdv_api.support.TestAccess.activePending()));
        UUID newId = UUID.randomUUID();
        Establishment[] created = new Establishment[1];
        UserEstablishment[] createdLink = new UserEstablishment[1];

        when(establishmentRepository.save(any(Establishment.class))).thenAnswer(invocation -> {
            Establishment e = invocation.getArgument(0);
            e.setId(newId);
            created[0] = e;
            return e;
        });
        when(userEstablishmentRepository.save(any(UserEstablishment.class))).thenAnswer(invocation -> {
            createdLink[0] = invocation.getArgument(0);
            return createdLink[0];
        });
        when(userEstablishmentRepository.findByUser_IdAndEstablishment_Id(creator.getId(), newId))
                .thenAnswer(invocation -> Optional.ofNullable(createdLink[0]));

        // 1ª chamada do Mobile: POST /establishments. O id enviado é ignorado.
        perform(post("/establishments")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":\"" + establishmentId + "\",\"name\":\"Novo Bar\","
                        + "\"defaultServiceFeePercentage\":10}"), creator)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(newId.toString()))
                .andExpect(jsonPath("$.name").value("Novo Bar"))
                .andExpect(jsonPath("$.active").value(true));

        assertThat(created[0].getName()).isEqualTo("Novo Bar");
        assertThat(created[0].getDefaultServiceFeePercentage()).isEqualByComparingTo(BigDecimal.TEN);
        assertThat(createdLink[0].getUser()).isSameAs(creator);
        assertThat(createdLink[0].getEstablishment()).isSameAs(created[0]);
        assertThat(createdLink[0].getRole()).isEqualTo(UserRoleEnum.OWNER);

        // O estabelecimento existente não foi tocado pelo id enviado no corpo.
        assertThat(establishment.getName()).isEqualTo("Bar do Teste");

        // 2ª chamada do Mobile: POST /establishments/{id} com o próprio userId e OWNER.
        perform(post("/establishments/" + newId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"" + creator.getId() + "\",\"role\":\"OWNER\"}"), creator)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(creator.getId().toString()))
                .andExpect(jsonPath("$.establishmentId").value(newId.toString()))
                .andExpect(jsonPath("$.role").value("OWNER"));

        // Um único vínculo foi criado nas duas chamadas.
        verify(userEstablishmentRepository, times(1)).save(any());
    }

    @Test
    void createWithoutSubscriptionStaysForbiddenAndCreatesNothing() throws Exception {
        UserModel creator = user("nosub@test.com");
        // Mesmo com o indicador antigo ligado, sem assinatura real não cria.
        creator.setSubscriptionActive(true);

        perform(post("/establishments")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Sem Assinatura\"}"), creator)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SUBSCRIPTION_REQUIRED"));

        verify(establishmentRepository, never()).save(any());
        verify(userEstablishmentRepository, never()).save(any());
    }

    // ---------- multiestabelecimento: OWNER de A não age em B ----------

    @Test
    void ownerOfACannotUpdateEstablishmentB() throws Exception {
        perform(put("/establishments/" + establishmentBId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Invadido por A\",\"active\":false}"), owner)
                .andExpect(status().isForbidden());

        assertEstablishmentBUntouched();
    }

    @Test
    void ownerOfACannotDeactivateEstablishmentB() throws Exception {
        perform(delete("/establishments/" + establishmentBId), owner)
                .andExpect(status().isForbidden());

        assertEstablishmentBUntouched();
    }

    @Test
    void ownerOfACannotAddWaiterToEstablishmentB() throws Exception {
        when(joinRequestService.hasAcceptedRequest(establishmentBId, candidate.getId()))
                .thenReturn(true);

        perform(addUser(establishmentBId, candidate.getId(), "WAITER"), owner)
                .andExpect(status().isForbidden());

        assertEstablishmentBUntouched();
    }

    @Test
    void ownerOfACannotMakeHimselfOwnerOfEstablishmentB() throws Exception {
        perform(addUser(establishmentBId, owner.getId(), "OWNER"), owner)
                .andExpect(status().isForbidden());

        assertEstablishmentBUntouched();
    }

    @Test
    void ownerOfBKeepsOwnAuthorizedOperations() throws Exception {
        when(establishmentRepository.save(any(Establishment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(userEstablishmentRepository.save(any(UserEstablishment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(joinRequestService.hasAcceptedRequest(establishmentBId, candidate.getId()))
                .thenReturn(true);

        // Confirmação idempotente do próprio vínculo OWNER em B.
        perform(addUser(establishmentBId, ownerB.getId(), "OWNER"), ownerB)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.establishmentId").value(establishmentBId.toString()))
                .andExpect(jsonPath("$.role").value("OWNER"));

        // Inclusão de WAITER em B, com solicitação aceita.
        perform(addUser(establishmentBId, candidate.getId(), "WAITER"), ownerB)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.establishmentId").value(establishmentBId.toString()))
                .andExpect(jsonPath("$.role").value("WAITER"));

        ArgumentCaptor<UserEstablishment> savedLink = ArgumentCaptor.forClass(UserEstablishment.class);
        verify(userEstablishmentRepository, times(1)).save(savedLink.capture());
        assertThat(savedLink.getValue().getEstablishment()).isSameAs(establishmentB);
        assertThat(savedLink.getValue().getUser()).isSameAs(candidate);

        // PUT e DELETE em B.
        perform(put("/establishments/" + establishmentBId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Bar B Renovado\",\"active\":true}"), ownerB)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Bar B Renovado"));

        perform(delete("/establishments/" + establishmentBId), ownerB)
                .andExpect(status().isNoContent());

        assertThat(establishmentB.getName()).isEqualTo("Bar B Renovado");
        assertThat(establishmentB.getActive()).isFalse();

        // E o OWNER de B também não consegue agir em A.
        perform(put("/establishments/" + establishmentId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Invadido por B\",\"active\":false}"), ownerB)
                .andExpect(status().isForbidden());

        assertThat(establishment.getName()).isEqualTo("Bar do Teste");
        assertThat(establishment.getActive()).isTrue();
    }

    // ---------- correções da auditoria da API ----------

    @Test
    void createValidatesNameAndServiceFeeRange() throws Exception {
        UserModel creator = user("valid@test.com");
        for (String body : List.of("{\"defaultServiceFeePercentage\":10}", "{\"name\":\"  \"}",
                "{\"name\":\"Bar\",\"defaultServiceFeePercentage\":-1}",
                "{\"name\":\"Bar\",\"defaultServiceFeePercentage\":100.01}",
                "{\"name\":\"Bar\",\"defaultServiceFeePercentage\":10.123}")) {
            perform(post("/establishments").contentType(MediaType.APPLICATION_JSON).content(body), creator)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        verify(establishmentRepository, never()).save(any());
    }

    @Test
    void updateWithoutActiveKeepsTheCurrentValue() throws Exception {
        when(establishmentRepository.save(any(Establishment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        perform(put("/establishments/" + establishmentId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Só o nome\"}"), owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Só o nome"))
                .andExpect(jsonPath("$.active").value(true));
        assertThat(establishment.getActive()).isTrue();

        perform(put("/establishments/" + establishmentId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"\"}"), owner)
                .andExpect(status().isBadRequest());
    }

    @Test
    void findAllListsOnlyActiveEstablishments() throws Exception {
        when(establishmentRepository.findByActiveTrueOrderByNameAsc()).thenReturn(List.of(establishment));

        perform(get("/establishments"), outsider)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.establishments[0].id").value(establishmentId.toString()))
                .andExpect(jsonPath("$.establishments.length()").value(1));
        verify(establishmentRepository, never()).findAll();
    }

    @Test
    void findByIdRequiresMembershipAndUnknownIs404() throws Exception {
        perform(get("/establishments/" + establishmentId), owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Bar do Teste"));
        perform(get("/establishments/" + establishmentId), waiter).andExpect(status().isOk());
        perform(get("/establishments/" + establishmentId), outsider).andExpect(status().isForbidden());

        UUID unknown = UUID.randomUUID();
        when(establishmentRepository.findById(unknown)).thenReturn(Optional.empty());
        perform(get("/establishments/" + unknown), owner)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void waiterRoleCheckIsOnlyForTheUserOrTheOwner() throws Exception {
        String path = "/establishments/establishment/" + establishmentId + "/user/" + waiter.getId() + "/waiter";
        when(userEstablishmentRepository.existsByUser_IdAndEstablishment_IdAndRole(
                waiter.getId(), establishmentId, UserRoleEnum.WAITER)).thenReturn(true);

        perform(get(path), waiter).andExpect(status().isOk());
        perform(get(path), owner).andExpect(status().isOk());
        perform(get(path), outsider).andExpect(status().isForbidden());
        perform(get(path), ownerB).andExpect(status().isForbidden());
    }

    private void assertEstablishmentBUntouched() {
        verify(establishmentRepository, never()).save(any());
        verify(userEstablishmentRepository, never()).save(any());
        assertThat(establishmentB.getName()).isEqualTo("Bar B");
        assertThat(establishmentB.getActive()).isTrue();
    }

    // ---------- helpers ----------

    private MockHttpServletRequestBuilder addUser(UUID userId, String role) {
        return addUser(establishmentId, userId, role);
    }

    private MockHttpServletRequestBuilder addUser(UUID targetEstablishmentId, UUID userId, String role) {
        return post("/establishments/" + targetEstablishmentId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"" + userId + "\",\"role\":\"" + role + "\"}");
    }

    private org.springframework.test.web.servlet.ResultActions perform(
            MockHttpServletRequestBuilder request,
            UserModel as
    ) throws Exception {
        Principal principal =
                new UsernamePasswordAuthenticationToken(as.getEmail(), null, List.of());
        return mockMvc.perform(request.principal(principal));
    }

    private UserModel user(String email) {
        UserModel user = new UserModel();
        user.setId(UUID.randomUUID());
        user.setEmail(email);
        user.setName(email);
        user.setActive(true);
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
        return user;
    }

    private void linkExisting(UserModel user, UserRoleEnum role) {
        linkExisting(user, establishment, role);
    }

    private void linkExisting(UserModel user, Establishment target, UserRoleEnum role) {
        UserEstablishment link = new UserEstablishment();
        link.setId(UUID.randomUUID());
        link.setUser(user);
        link.setEstablishment(target);
        link.setRole(role);
        when(userEstablishmentRepository.findByUser_IdAndEstablishment_Id(user.getId(), target.getId()))
                .thenReturn(Optional.of(link));
    }
}
