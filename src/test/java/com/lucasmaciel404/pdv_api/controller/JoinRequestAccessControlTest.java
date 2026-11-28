package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.enums.model.JoinRequestStatus;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.mapper.EstablishmentMapper;
import com.lucasmaciel404.pdv_api.exception.GlobalExceptionHandler;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.EstablishmentJoinRequest;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentJoinRequestRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.EstablishmentJoinRequestService;
import com.lucasmaciel404.pdv_api.service.EstablishmentService;
import com.lucasmaciel404.pdv_api.service.EstablishmentUserLookupService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.security.Principal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Solicitações de entrada e consulta de usuários, com os serviços reais e
 * repositórios em memória (com estado), para verificar transições e
 * duplicações.
 *
 * <pre>
 * Estabelecimento A: ownerA (OWNER), waiterA (WAITER)
 * Estabelecimento B: ownerB (OWNER)
 * alice, bob: sem vínculo
 * </pre>
 */
class JoinRequestAccessControlTest {

    private final Map<UUID, EstablishmentJoinRequest> requests = new HashMap<>();
    private final List<UserEstablishment> links = new ArrayList<>();
    private final Map<UUID, UserModel> users = new HashMap<>();

    private MockMvc mockMvc;

    private Establishment establishmentA;
    private Establishment establishmentB;
    private UserModel ownerA;
    private UserModel waiterA;
    private UserModel ownerB;
    private UserModel alice;
    private UserModel bob;

    @BeforeEach
    void setUp() {
        UserRepository userRepository = mock(UserRepository.class);
        UserEstablishmentRepository userEstablishmentRepository = mock(UserEstablishmentRepository.class);
        EstablishmentJoinRequestRepository joinRepository = mock(EstablishmentJoinRequestRepository.class);
        EstablishmentRepository establishmentRepository = mock(EstablishmentRepository.class);

        fakeUsers(userRepository);
        fakeLinks(userEstablishmentRepository);
        fakeJoinRequests(joinRepository);

        AccessService accessService = com.lucasmaciel404.pdv_api.support.TestAccess.accessService(userRepository, userEstablishmentRepository);
        EstablishmentContextResolver resolver =
                new EstablishmentContextResolver(accessService, userEstablishmentRepository);

        EstablishmentJoinRequestService joinService = new EstablishmentJoinRequestService(
                joinRepository, establishmentRepository, userEstablishmentRepository,
                userRepository, accessService);
        EstablishmentService establishmentService = com.lucasmaciel404.pdv_api.support.TestAccess.establishmentService(
                establishmentRepository, userEstablishmentRepository, userRepository,
                joinService, accessService);
        EstablishmentUserLookupService lookupService = new EstablishmentUserLookupService(
                resolver, joinRepository, userEstablishmentRepository, userRepository);

        mockMvc = MockMvcBuilders.standaloneSetup(
                        new EstablishmentJoinRequestController(joinService),
                        new UserController(lookupService),
                        new EstablishmentController(
                                establishmentService, new EstablishmentMapper(), userEstablishmentRepository)
                )
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        establishmentA = establishment("Bar A", establishmentRepository);
        establishmentB = establishment("Bar B", establishmentRepository);

        ownerA = user("owner-a@test.com");
        waiterA = user("waiter-a@test.com");
        ownerB = user("owner-b@test.com");
        alice = user("alice@test.com");
        bob = user("bob@test.com");

        addLink(ownerA, establishmentA, UserRoleEnum.OWNER);
        addLink(waiterA, establishmentA, UserRoleEnum.WAITER);
        addLink(ownerB, establishmentB, UserRoleEnum.OWNER);
    }

    // ---------- criação ----------

    @Test
    void requestIsAlwaysCreatedForTheAuthenticatedUser() throws Exception {
        perform(post("/establishment-join-requests")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"establishmentId\":\"" + establishmentA.getId()
                        + "\",\"userId\":\"" + bob.getId() + "\"}"), alice)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").value(alice.getId().toString()))
                .andExpect(jsonPath("$.establishmentId").value(establishmentA.getId().toString()))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.id").exists());

        assertThat(requests.values()).singleElement()
                .satisfies(r -> assertThat(r.getUserId()).isEqualTo(alice.getId()));
        assertThat(requests.values()).noneMatch(r -> r.getUserId().equals(bob.getId()));
    }

    @Test
    void duplicatePendingRequestAndExistingMemberAreRejected() throws Exception {
        createRequest(alice, establishmentA);

        perform(createRequestCall(establishmentA), alice)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JOIN_REQUEST_PENDING_EXISTS"));

        perform(createRequestCall(establishmentA), waiterA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_MEMBER"));

        assertThat(requests).hasSize(1);
    }

    // ---------- quem administra ----------

    @Test
    void nonOwnerCannotListApproveOrReject() throws Exception {
        UUID requestId = createRequest(alice, establishmentA);

        for (UserModel intruder : List.of(alice, bob, waiterA)) {
            perform(get("/establishment-join-requests/establishment/" + establishmentA.getId()), intruder)
                    .andExpect(status().isForbidden());
            perform(get("/establishment-join-requests/establishment/" + establishmentA.getId() + "/pending"), intruder)
                    .andExpect(status().isForbidden());
            perform(decide(requestId, "ACCEPTED"), intruder).andExpect(status().isForbidden());
            perform(decide(requestId, "REJECTED"), intruder).andExpect(status().isForbidden());
        }

        assertThat(requests.get(requestId).getStatus()).isEqualTo(JoinRequestStatus.PENDING);
        assertThat(linksOf(alice)).isEmpty();
    }

    @Test
    void ownerOfACannotManageRequestsOfB() throws Exception {
        UUID requestInB = createRequest(alice, establishmentB);

        perform(get("/establishment-join-requests/establishment/" + establishmentB.getId()), ownerA)
                .andExpect(status().isForbidden());
        perform(get("/establishment-join-requests/establishment/" + establishmentB.getId() + "/pending"), ownerA)
                .andExpect(status().isForbidden());
        perform(decide(requestInB, "ACCEPTED"), ownerA).andExpect(status().isForbidden());
        perform(decide(requestInB, "REJECTED"), ownerA).andExpect(status().isForbidden());

        // A listagem de A não mostra solicitações de B.
        perform(get("/establishment-join-requests/establishment/" + establishmentA.getId()), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        assertThat(requests.get(requestInB).getStatus()).isEqualTo(JoinRequestStatus.PENDING);
        assertThat(linksOf(alice)).isEmpty();
    }

    // ---------- aceitar / rejeitar ----------

    @Test
    void acceptingCreatesExactlyOneWaiterLinkAndRepeatingDoesNotDuplicate() throws Exception {
        UUID requestId = createRequest(alice, establishmentA);

        perform(get("/establishment-join-requests/establishment/" + establishmentA.getId() + "/pending"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].userId").value(alice.getId().toString()));

        perform(decide(requestId, "ACCEPTED"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        assertThat(linksOf(alice)).singleElement().satisfies(link -> {
            assertThat(link.getEstablishment()).isSameAs(establishmentA);
            assertThat(link.getRole()).isEqualTo(UserRoleEnum.WAITER);
        });

        // Repetição da aprovação.
        perform(decide(requestId, "ACCEPTED"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        // Chamada seguinte do fluxo atual do Mobile.
        perform(post("/establishments/" + establishmentA.getId())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"" + alice.getId() + "\",\"role\":\"WAITER\"}"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("WAITER"));

        assertThat(linksOf(alice)).hasSize(1);
    }

    @Test
    void ownerRejectsAndDecisionCannotBeReversed() throws Exception {
        UUID rejected = createRequest(alice, establishmentA);
        UUID accepted = createRequest(bob, establishmentA);

        perform(decide(rejected, "REJECTED"), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        perform(decide(rejected, "REJECTED"), ownerA).andExpect(status().isOk());
        perform(decide(rejected, "ACCEPTED"), ownerA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JOIN_REQUEST_ALREADY_DECIDED"));
        assertThat(linksOf(alice)).isEmpty();

        perform(decide(accepted, "ACCEPTED"), ownerA).andExpect(status().isOk());
        perform(decide(accepted, "REJECTED"), ownerA)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JOIN_REQUEST_ALREADY_DECIDED"));
        assertThat(requests.get(accepted).getStatus()).isEqualTo(JoinRequestStatus.ACCEPTED);
        assertThat(linksOf(bob)).hasSize(1);
    }

    @Test
    void pendingIsNotAValidDecision() throws Exception {
        UUID requestId = createRequest(alice, establishmentA);

        perform(decide(requestId, "PENDING"), ownerA).andExpect(status().isBadRequest());
        perform(decide(UUID.randomUUID(), "ACCEPTED"), ownerA).andExpect(status().isNotFound());
    }

    // ---------- solicitações do próprio usuário ----------

    @Test
    void userListsOnlyOwnRequests() throws Exception {
        createRequest(alice, establishmentA);
        createRequest(alice, establishmentB);
        createRequest(bob, establishmentA);

        perform(get("/establishment-join-requests/me"), alice)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].userId",
                        containsInAnyOrder(alice.getId().toString(), alice.getId().toString())));
    }

    @Test
    void userCancelsOnlyOwnPendingRequest() throws Exception {
        UUID alicePending = createRequest(alice, establishmentA);
        UUID aliceToAccept = createRequest(alice, establishmentB);

        // Outra pessoa, inclusive o OWNER, não cancela a solicitação de alice.
        perform(delete("/establishment-join-requests/" + alicePending), bob)
                .andExpect(status().isNotFound());
        perform(delete("/establishment-join-requests/" + alicePending), ownerA)
                .andExpect(status().isNotFound());
        assertThat(requests).containsKey(alicePending);

        perform(delete("/establishment-join-requests/" + alicePending), alice)
                .andExpect(status().isNoContent());
        assertThat(requests).doesNotContainKey(alicePending);

        perform(decide(aliceToAccept, "ACCEPTED"), ownerB).andExpect(status().isOk());
        perform(delete("/establishment-join-requests/" + aliceToAccept), alice)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JOIN_REQUEST_NOT_PENDING"));
        assertThat(requests).containsKey(aliceToAccept);
    }

    // ---------- POST /users/by-ids ----------

    @Test
    void usersByIdsReturnsOnlyPeopleRelatedToTheOwnersEstablishment() throws Exception {
        createRequest(alice, establishmentA);
        createRequest(bob, establishmentB);

        String allIds = "[\"" + alice.getId() + "\",\"" + bob.getId() + "\",\""
                + waiterA.getId() + "\",\"" + ownerB.getId() + "\"]";

        perform(usersByIds(allIds), ownerA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].email",
                        containsInAnyOrder("alice@test.com", "waiter-a@test.com")));

        perform(usersByIds(allIds), ownerB)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].email",
                        containsInAnyOrder("bob@test.com", "owner-b@test.com")));
    }

    @Test
    void usersByIdsRequiresOwnerRole() throws Exception {
        String ids = "[\"" + alice.getId() + "\"]";

        perform(usersByIds(ids), waiterA)
                .andExpect(status().isForbidden());

        perform(usersByIds(ids), bob)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEMBERSHIP_REQUIRED"));

        // OWNER de A pedindo o contexto de B.
        perform(usersByIds(ids).header(EstablishmentContextResolver.HEADER, establishmentB.getId()), ownerA)
                .andExpect(status().isForbidden());
    }

    // ---------- helpers HTTP ----------

    private UUID createRequest(UserModel as, Establishment establishment) throws Exception {
        String body = perform(createRequestCall(establishment), as)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = body.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
        return UUID.fromString(id);
    }

    private MockHttpServletRequestBuilder createRequestCall(Establishment establishment) {
        return post("/establishment-join-requests")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"establishmentId\":\"" + establishment.getId() + "\"}");
    }

    private MockHttpServletRequestBuilder decide(UUID requestId, String status) {
        return patch("/establishment-join-requests/" + requestId + "/status")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"" + status + "\"}");
    }

    private MockHttpServletRequestBuilder usersByIds(String jsonIds) {
        return post("/users/by-ids")
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonIds);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, UserModel as) throws Exception {
        Principal principal = new UsernamePasswordAuthenticationToken(as.getEmail(), null, List.of());
        return mockMvc.perform(request.principal(principal));
    }

    // ---------- dados ----------

    private Establishment establishment(String name, EstablishmentRepository repository) {
        Establishment e = new Establishment();
        e.setId(UUID.randomUUID());
        e.setName(name);
        e.setActive(true);
        when(repository.findById(e.getId())).thenReturn(Optional.of(e));
        return e;
    }

    private UserModel user(String email) {
        UserModel user = new UserModel();
        user.setId(UUID.randomUUID());
        user.setEmail(email);
        user.setName(email);
        user.setActive(true);
        users.put(user.getId(), user);
        return user;
    }

    private void addLink(UserModel user, Establishment establishment, UserRoleEnum role) {
        UserEstablishment link = new UserEstablishment();
        link.setId(UUID.randomUUID());
        link.setUser(user);
        link.setEstablishment(establishment);
        link.setRole(role);
        links.add(link);
    }

    private List<UserEstablishment> linksOf(UserModel user) {
        return links.stream().filter(l -> l.getUser().getId().equals(user.getId())).toList();
    }

    // ---------- repositórios em memória ----------

    private void fakeUsers(UserRepository repository) {
        when(repository.findByEmail(any())).thenAnswer(i -> users.values().stream()
                .filter(u -> u.getEmail().equals(i.getArgument(0)))
                .findFirst());
        when(repository.findById(any())).thenAnswer(i -> Optional.ofNullable(users.get(i.<UUID>getArgument(0))));
        when(repository.findAllById(any())).thenAnswer(i -> StreamSupport
                .stream(i.<Iterable<UUID>>getArgument(0).spliterator(), false)
                .map(users::get)
                .filter(java.util.Objects::nonNull)
                .toList());
    }

    private void fakeLinks(UserEstablishmentRepository repository) {
        when(repository.findByUser_IdAndEstablishment_Id(any(), any())).thenAnswer(i -> links.stream()
                .filter(l -> l.getUser().getId().equals(i.getArgument(0))
                        && l.getEstablishment().getId().equals(i.getArgument(1)))
                .findFirst());
        when(repository.findAllByUser_Id(any())).thenAnswer(i -> links.stream()
                .filter(l -> l.getUser().getId().equals(i.getArgument(0)))
                .toList());
        when(repository.findAllByEstablishment_IdAndUser_IdIn(any(), anyCollection())).thenAnswer(i -> {
            Collection<UUID> ids = i.getArgument(1);
            return links.stream()
                    .filter(l -> l.getEstablishment().getId().equals(i.getArgument(0))
                            && ids.contains(l.getUser().getId()))
                    .toList();
        });
        when(repository.save(any(UserEstablishment.class))).thenAnswer(i -> {
            UserEstablishment link = i.getArgument(0);
            boolean duplicate = links.stream().anyMatch(l ->
                    l.getUser().getId().equals(link.getUser().getId())
                            && l.getEstablishment().getId().equals(link.getEstablishment().getId()));
            if (duplicate) {
                // Mesma regra da restrição única (user_id, establishment_id).
                throw new DataIntegrityViolationException("duplicate user_establishment");
            }
            link.setId(UUID.randomUUID());
            links.add(link);
            return link;
        });
    }

    private void fakeJoinRequests(EstablishmentJoinRequestRepository repository) {
        when(repository.save(any(EstablishmentJoinRequest.class))).thenAnswer(i -> {
            EstablishmentJoinRequest r = i.getArgument(0);
            if (r.getId() == null) {
                r.setId(UUID.randomUUID());
            }
            requests.put(r.getId(), r);
            return r;
        });
        when(repository.findById(any())).thenAnswer(i -> Optional.ofNullable(requests.get(i.<UUID>getArgument(0))));
        org.mockito.Mockito.doAnswer(i -> requests.remove(i.<EstablishmentJoinRequest>getArgument(0).getId()))
                .when(repository).delete(any(EstablishmentJoinRequest.class));
        when(repository.existsByEstablishmentIdAndUserIdAndStatus(any(), any(), any())).thenAnswer(i ->
                requests.values().stream().anyMatch(r ->
                        r.getEstablishmentId().equals(i.getArgument(0))
                                && r.getUserId().equals(i.getArgument(1))
                                && r.getStatus() == i.getArgument(2)));
        when(repository.findByEstablishmentId(any())).thenAnswer(i -> requests.values().stream()
                .filter(r -> r.getEstablishmentId().equals(i.getArgument(0))).toList());
        when(repository.findByEstablishmentIdAndStatus(any(), any())).thenAnswer(i -> requests.values().stream()
                .filter(r -> r.getEstablishmentId().equals(i.getArgument(0)) && r.getStatus() == i.getArgument(1))
                .toList());
        when(repository.findByUserId(any())).thenAnswer(i -> requests.values().stream()
                .filter(r -> r.getUserId().equals(i.getArgument(0))).toList());
        when(repository.findByEstablishmentIdAndUserIdIn(any(), anyCollection())).thenAnswer(i -> {
            Collection<UUID> ids = i.getArgument(1);
            return requests.values().stream()
                    .filter(r -> r.getEstablishmentId().equals(i.getArgument(0)) && ids.contains(r.getUserId()))
                    .toList();
        });
    }
}
