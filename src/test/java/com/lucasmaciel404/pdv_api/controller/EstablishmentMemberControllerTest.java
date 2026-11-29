package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.exception.GlobalExceptionHandler;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentJoinRequestRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.service.EstablishmentMemberService;
import com.lucasmaciel404.pdv_api.service.EstablishmentUserLookupService;
import com.lucasmaciel404.pdv_api.support.TestAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * /establishments/{id}/members com o serviço e o AccessService reais e
 * repositórios simulados que guardam os vínculos em memória: permissões,
 * isolamento, validação, proteção do último OWNER e contrato JSON.
 * Persistência, transação e concorrência: EstablishmentMemberIntegrationTest.
 *
 * <pre>
 * A: ownerA (OWNER), waiterA (WAITER), waiterA2 (WAITER)
 * B: ownerB (OWNER), waiterB (WAITER)
 * C: ownerC (OWNER), sem funcionários
 * lonely: nenhum vínculo
 * </pre>
 */
class EstablishmentMemberControllerTest {

    private UserRepository userRepository;
    private UserEstablishmentRepository linkRepository;
    private EstablishmentRepository establishmentRepository;
    private EstablishmentJoinRequestRepository joinRequestRepository;
    private MockMvc mockMvc;

    private final Map<UUID, List<UserEstablishment>> linksByUser = new HashMap<>();
    private final Map<UUID, List<UserEstablishment>> linksByEstablishment = new HashMap<>();

    private Establishment establishmentA;
    private Establishment establishmentB;
    private Establishment establishmentC;
    private UserModel ownerA;
    private UserModel waiterA;
    private UserModel waiterA2;
    private UserModel ownerB;
    private UserModel waiterB;
    private UserModel ownerC;
    private UserModel lonely;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        linkRepository = mock(UserEstablishmentRepository.class);
        establishmentRepository = mock(EstablishmentRepository.class);
        joinRequestRepository = mock(EstablishmentJoinRequestRepository.class);

        AccessService accessService = TestAccess.accessService(userRepository, linkRepository);
        EstablishmentMemberService service = new EstablishmentMemberService(
                accessService, establishmentRepository, linkRepository, joinRequestRepository);

        mockMvc = MockMvcBuilders.standaloneSetup(
                        new EstablishmentMemberController(service),
                        new UserController(mock(EstablishmentUserLookupService.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        establishmentA = establishment("Bar A");
        establishmentB = establishment("Bar B");
        establishmentC = establishment("Bar C");

        ownerA = user("owner-a@test.com", "Ana");
        waiterA = user("waiter-a@test.com", "Bruno");
        waiterA2 = user("waiter-a2@test.com", "alice");
        ownerB = user("owner-b@test.com", "Beatriz");
        waiterB = user("waiter-b@test.com", "Caio");
        ownerC = user("owner-c@test.com", "Clara");
        lonely = user("lonely@test.com", "Sem vínculo");

        link(ownerA, establishmentA, UserRoleEnum.OWNER);
        link(waiterA, establishmentA, UserRoleEnum.WAITER);
        link(waiterA2, establishmentA, UserRoleEnum.WAITER);
        link(ownerB, establishmentB, UserRoleEnum.OWNER);
        link(waiterB, establishmentB, UserRoleEnum.WAITER);
        link(ownerC, establishmentC, UserRoleEnum.OWNER);

        // Vínculos em memória: as consultas refletem as operações anteriores.
        when(linkRepository.findMembers(any())).thenAnswer(inv ->
                new ArrayList<>(linksByEstablishment.getOrDefault(inv.getArgument(0, UUID.class), List.of())));
        when(linkRepository.countActiveByEstablishmentAndRole(any(), any())).thenAnswer(inv ->
                linksByEstablishment.getOrDefault(inv.getArgument(0, UUID.class), List.of()).stream()
                        .filter(l -> l.getRole() == inv.getArgument(1, UserRoleEnum.class))
                        .filter(l -> Boolean.TRUE.equals(l.getUser().getActive()))
                        .count());
        when(linkRepository.findByUser_IdAndEstablishment_Id(any(), any())).thenAnswer(inv ->
                linksByEstablishment.getOrDefault(inv.getArgument(1, UUID.class), List.of()).stream()
                        .filter(l -> l.getUser().getId().equals(inv.getArgument(0, UUID.class)))
                        .findFirst());
        when(linkRepository.existsByUser_IdAndEstablishment_IdAndRole(any(), any(), any())).thenAnswer(inv ->
                linksByEstablishment.getOrDefault(inv.getArgument(1, UUID.class), List.of()).stream()
                        .anyMatch(l -> l.getUser().getId().equals(inv.getArgument(0, UUID.class))
                                && l.getRole() == inv.getArgument(2, UserRoleEnum.class)));
        when(linkRepository.save(any(UserEstablishment.class))).thenAnswer(inv -> inv.getArgument(0));
        org.mockito.Mockito.doAnswer(inv -> {
            UserEstablishment link = inv.getArgument(0);
            linksByEstablishment.get(link.getEstablishment().getId()).remove(link);
            linksByUser.get(link.getUser().getId()).remove(link);
            return null;
        }).when(linkRepository).delete(any(UserEstablishment.class));
        when(establishmentRepository.lockById(any())).thenAnswer(inv -> Optional.empty());
        when(establishmentRepository.lockById(establishmentA.getId())).thenReturn(Optional.of(establishmentA));
        when(establishmentRepository.lockById(establishmentB.getId())).thenReturn(Optional.of(establishmentB));
        when(establishmentRepository.lockById(establishmentC.getId())).thenReturn(Optional.of(establishmentC));
    }

    // ---------------------------------------------------------------------
    // Listagem
    // ---------------------------------------------------------------------

    @Test
    void ownerListsMembersOwnersFirstThenByNameWithoutSensitiveData() throws Exception {
        MvcResult result = perform(get(members(establishmentA)), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].userId").value(ownerA.getId().toString()))
                .andExpect(jsonPath("$[0].name").value("Ana"))
                .andExpect(jsonPath("$[0].email").value("owner-a@test.com"))
                .andExpect(jsonPath("$[0].role").value("OWNER"))
                .andExpect(jsonPath("$[0].userActive").value(true))
                // WAITERs por nome, sem diferenciar maiúsculas: alice, Bruno.
                .andExpect(jsonPath("$[1].name").value("alice"))
                .andExpect(jsonPath("$[2].name").value("Bruno"))
                .andExpect(jsonPath("$[*].role").value(containsInAnyOrder("OWNER", "WAITER", "WAITER")))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        for (String forbidden : List.of("password", "stripeCustomerId", "subscriptionId", "token", "secret")) {
            assertThat(body).doesNotContainIgnoringCase(forbidden);
        }
        assertThat(body).doesNotContain(establishmentB.getId().toString());
    }

    @Test
    void establishmentWithoutEmployeesListsOnlyItsOwner() throws Exception {
        perform(get(members(establishmentC)), ownerC)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].userId").value(ownerC.getId().toString()))
                .andExpect(jsonPath("$[0].role").value("OWNER"));
    }

    // ---------------------------------------------------------------------
    // Permissões e isolamento
    // ---------------------------------------------------------------------

    @Test
    void waiterCannotListChangeRolesOrRemoveIncludingItsOwnRole() throws Exception {
        perform(get(members(establishmentA)), waiterA)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        // Elevar o próprio papel ou o de outro.
        perform(role(establishmentA, waiterA, "OWNER"), waiterA)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));
        perform(role(establishmentA, waiterA2, "OWNER"), waiterA)
                .andExpect(status().isForbidden());
        perform(role(establishmentA, ownerA, "WAITER"), waiterA)
                .andExpect(status().isForbidden());

        perform(delete(member(establishmentA, waiterA2)), waiterA).andExpect(status().isForbidden());
        perform(delete(member(establishmentA, ownerA)), waiterA).andExpect(status().isForbidden());

        assertThat(roleOf(waiterA, establishmentA)).isEqualTo(UserRoleEnum.WAITER);
        assertThat(roleOf(ownerA, establishmentA)).isEqualTo(UserRoleEnum.OWNER);
        assertNoWrites();
        // Quem não é OWNER não chega a travar o estabelecimento.
        verify(establishmentRepository, never()).lockById(any());
    }

    @Test
    void ownerOfAnotherEstablishmentAndUsersWithoutLinkAreDenied() throws Exception {
        perform(get(members(establishmentB)), ownerA).andExpect(status().isForbidden());
        perform(role(establishmentB, waiterB, "OWNER"), ownerA).andExpect(status().isForbidden());
        perform(delete(member(establishmentB, waiterB)), ownerA).andExpect(status().isForbidden());
        perform(get(members(establishmentA)), lonely).andExpect(status().isForbidden());

        // Estabelecimento inexistente: 403, sem revelar se o id existe.
        perform(get("/establishments/" + UUID.randomUUID() + "/members"), ownerA)
                .andExpect(status().isForbidden());

        assertThat(roleOf(waiterB, establishmentB)).isEqualTo(UserRoleEnum.WAITER);
        assertNoWrites();
    }

    @Test
    void ownerCannotReachAMemberOfAnotherEstablishmentThroughItsOwnId() throws Exception {
        // establishmentId de A (onde é OWNER) com o userId de um membro de B.
        perform(role(establishmentA, waiterB, "OWNER"), ownerA)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(EstablishmentMemberService.CODE_MEMBER_NOT_FOUND));
        perform(delete(member(establishmentA, ownerB)), ownerA)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(EstablishmentMemberService.CODE_MEMBER_NOT_FOUND));

        assertThat(roleOf(waiterB, establishmentB)).isEqualTo(UserRoleEnum.WAITER);
        assertThat(roleOf(ownerB, establishmentB)).isEqualTo(UserRoleEnum.OWNER);
        assertNoWrites();
    }

    // ---------------------------------------------------------------------
    // Alteração de papel
    // ---------------------------------------------------------------------

    @Test
    void ownerPromotesAndDemotesWhileAnotherOwnerRemains() throws Exception {
        perform(role(establishmentA, waiterA, "OWNER"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(waiterA.getId().toString()))
                .andExpect(jsonPath("$.role").value("OWNER"));
        assertThat(roleOf(waiterA, establishmentA)).isEqualTo(UserRoleEnum.OWNER);

        // Com dois OWNERs, o primeiro pode se rebaixar.
        perform(role(establishmentA, ownerA, "WAITER"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("WAITER"));
        assertThat(roleOf(ownerA, establishmentA)).isEqualTo(UserRoleEnum.WAITER);

        // Rebaixado, já não administra.
        perform(get(members(establishmentA)), ownerA).andExpect(status().isForbidden());
    }

    @Test
    void sameRoleIsIdempotentAndDoesNotWrite() throws Exception {
        perform(role(establishmentA, waiterA, "WAITER"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("WAITER"));
        verify(linkRepository, never()).save(any());
    }

    @Test
    void invalidRolesAndBodiesAreRejected() throws Exception {
        perform(role(establishmentA, waiterA, "USER"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(EstablishmentMemberService.CODE_INVALID_ROLE));
        perform(role(establishmentA, waiterA, "ADMIN"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        perform(patch(member(establishmentA, waiterA) + "/role")
                .contentType(MediaType.APPLICATION_JSON).content("{}"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        perform(patch("/establishments/" + establishmentA.getId() + "/members/nao-e-uuid/role")
                .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"OWNER\"}"), ownerA)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        assertThat(roleOf(waiterA, establishmentA)).isEqualTo(UserRoleEnum.WAITER);
        assertNoWrites();
    }

    // ---------------------------------------------------------------------
    // Último OWNER
    // ---------------------------------------------------------------------

    @Test
    void lastOwnerCannotBeDemotedOrRemoved() throws Exception {
        perform(role(establishmentA, ownerA, "WAITER"), ownerA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(EstablishmentMemberService.CODE_LAST_OWNER));
        perform(delete(member(establishmentA, ownerA)), ownerA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(EstablishmentMemberService.CODE_LAST_OWNER));

        assertThat(roleOf(ownerA, establishmentA)).isEqualTo(UserRoleEnum.OWNER);
        assertNoWrites();
    }

    @Test
    void anOwnerWithInactiveAccountDoesNotCountAsTheRemainingOwner() throws Exception {
        perform(role(establishmentA, waiterA, "OWNER"), ownerA).andExpect(status().isOk());
        waiterA.setActive(false); // conta desativada na plataforma

        perform(role(establishmentA, ownerA, "WAITER"), ownerA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(EstablishmentMemberService.CODE_LAST_OWNER));
        perform(delete(member(establishmentA, ownerA)), ownerA)
                .andExpect(status().isConflict());

        // O OWNER inativo pode ser removido: o ativo continua.
        perform(delete(member(establishmentA, waiterA)), ownerA).andExpect(status().isNoContent());
    }

    // ---------------------------------------------------------------------
    // Remoção
    // ---------------------------------------------------------------------

    @Test
    void removalDeletesOnlyTheLinkAndTheJoinRequestsNeverTheAccount() throws Exception {
        perform(delete(member(establishmentA, waiterA)), ownerA).andExpect(status().isNoContent());

        assertThat(linkRepository.findByUser_IdAndEstablishment_Id(waiterA.getId(), establishmentA.getId()))
                .isEmpty();
        verify(joinRequestRepository).deleteByEstablishmentIdAndUserId(establishmentA.getId(), waiterA.getId());
        verify(userRepository, never()).delete(any());
        verify(userRepository, never()).deleteById(any());
        verify(userRepository, never()).deleteAll(any());

        perform(get(members(establishmentA)), ownerA)
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[*].userId").value(containsInAnyOrder(
                        ownerA.getId().toString(), waiterA2.getId().toString())));

        // Removido: já não acessa o estabelecimento; repetir a remoção é 404.
        perform(get(members(establishmentA)), waiterA).andExpect(status().isForbidden());
        perform(delete(member(establishmentA, waiterA)), ownerA)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(EstablishmentMemberService.CODE_MEMBER_NOT_FOUND));
    }

    @Test
    void thereIsNoRouteThatDeletesTheGlobalUserAccount() throws Exception {
        int status = perform(delete("/users/" + waiterA.getId()), ownerA).andReturn().getResponse().getStatus();
        assertThat(status).isIn(404, 405);
        status = perform(delete("/establishments/" + establishmentA.getId() + "/members"), ownerA)
                .andReturn().getResponse().getStatus();
        assertThat(status).isIn(404, 405);

        verify(userRepository, never()).delete(any());
        verify(userRepository, never()).deleteById(any());
        assertNoWrites();
    }

    @Test
    void unknownMemberIsNotFound() throws Exception {
        UUID stranger = UUID.randomUUID();
        perform(patch("/establishments/" + establishmentA.getId() + "/members/" + stranger + "/role")
                .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"WAITER\"}"), ownerA)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(EstablishmentMemberService.CODE_MEMBER_NOT_FOUND));
        perform(delete("/establishments/" + establishmentA.getId() + "/members/" + lonely.getId()), ownerA)
                .andExpect(status().isNotFound());
        assertNoWrites();
    }

    @Test
    void theEstablishmentIsLockedBeforeTheMembershipsAreRead() throws Exception {
        perform(role(establishmentA, waiterA, "OWNER"), ownerA).andExpect(status().isOk());

        InOrder order = inOrder(establishmentRepository, linkRepository);
        order.verify(establishmentRepository).lockById(establishmentA.getId());
        order.verify(linkRepository).findByUser_IdAndEstablishment_Id(ownerA.getId(), establishmentA.getId());
        order.verify(linkRepository).findByUser_IdAndEstablishment_Id(waiterA.getId(), establishmentA.getId());
        order.verify(linkRepository).save(any());

        // Listar não trava nada.
        perform(get(members(establishmentA)), ownerA).andExpect(status().isOk());
        verify(establishmentRepository, org.mockito.Mockito.times(1)).lockById(any());
    }

    // ---------------------------------------------------------------------
    // Auxiliares
    // ---------------------------------------------------------------------

    private void assertNoWrites() {
        verify(linkRepository, never()).save(any());
        verify(linkRepository, never()).delete(any());
        verify(joinRequestRepository, never()).deleteByEstablishmentIdAndUserId(any(), any());
        verifyNoInteractions(joinRequestRepository);
        verify(userRepository, never()).delete(any());
    }

    private UserRoleEnum roleOf(UserModel user, Establishment establishment) {
        return linksByEstablishment.get(establishment.getId()).stream()
                .filter(l -> l.getUser().getId().equals(user.getId()))
                .map(UserEstablishment::getRole)
                .findFirst().orElse(null);
    }

    private static String members(Establishment e) {
        return "/establishments/" + e.getId() + "/members";
    }

    private static String member(Establishment e, UserModel u) {
        return members(e) + "/" + u.getId();
    }

    private static MockHttpServletRequestBuilder role(Establishment e, UserModel u, String role) {
        return patch(member(e, u) + "/role")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\":\"" + role + "\"}");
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
        linksByEstablishment.put(e.getId(), new ArrayList<>());
        return e;
    }

    private UserModel user(String email, String name) {
        UserModel user = new UserModel();
        user.setId(UUID.randomUUID());
        user.setEmail(email);
        user.setName(name);
        user.setPassword("$2a$10$hash-que-nunca-pode-aparecer");
        user.setStripeCustomerId("cus_nunca_exposto");
        user.setRole(UserRoleEnum.USER);
        user.setActive(true);
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
        linksByUser.put(user.getId(), new ArrayList<>());
        when(linkRepository.findAllByUser_Id(user.getId())).thenAnswer(inv -> linksByUser.get(user.getId()));
        return user;
    }

    private void link(UserModel user, Establishment establishment, UserRoleEnum role) {
        UserEstablishment link = new UserEstablishment();
        link.setId(UUID.randomUUID());
        link.setUser(user);
        link.setEstablishment(establishment);
        link.setRole(role);
        linksByUser.get(user.getId()).add(link);
        linksByEstablishment.get(establishment.getId()).add(link);
    }
}
