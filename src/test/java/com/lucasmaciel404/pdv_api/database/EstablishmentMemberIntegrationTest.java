package com.lucasmaciel404.pdv_api.database;

import com.lucasmaciel404.pdv_api.dto.enums.model.JoinRequestStatus;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.response.EstablishmentMemberResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.EstablishmentJoinRequest;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentJoinRequestRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.service.EstablishmentJoinRequestService;
import com.lucasmaciel404.pdv_api.service.EstablishmentMemberService;
import com.lucasmaciel404.pdv_api.service.EstablishmentService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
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
 * Gestão de funcionários em PostgreSQL 16.15 descartável (todas as
 * migrations, Hibernate em validate): persistência, remoção sem apagar a
 * conta, solicitações de entrada, último OWNER e operações simultâneas.
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "jwt.secret=test-secret-with-at-least-256-bits-0123456789abcdef",
        "jwt.expiration=3600000",
        "stripe.secret-key=sk_test_dummy",
        "stripe.webhook-secret=whsec_dummy",
        "resend.api.key=re_dummy",
        "documents.encryption.keys=v1:MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "documents.encryption.active-key=v1"
})
@Testcontainers(disabledWithoutDocker = true)
class EstablishmentMemberIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private EstablishmentMemberService members;
    @Autowired private EstablishmentJoinRequestService joinRequests;
    @Autowired private EstablishmentService establishmentService;
    @Autowired private AccessService accessService;
    @Autowired private EstablishmentRepository establishmentRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserEstablishmentRepository linkRepository;
    @Autowired private EstablishmentJoinRequestRepository joinRequestRepository;

    // ---------------------------------------------------------------------
    // Listagem e papéis
    // ---------------------------------------------------------------------

    @Test
    void listsMembersAndPersistsRoleChangesKeepingAnOwner() {
        Shop s = shop();
        UserModel waiter = s.waiterViaJoinRequest("garcom");

        assertThat(members.list(s.id(), s.owner.getEmail()))
                .extracting(EstablishmentMemberResponse::userId, EstablishmentMemberResponse::role)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(s.owner.getId(), UserRoleEnum.OWNER),
                        org.assertj.core.groups.Tuple.tuple(waiter.getId(), UserRoleEnum.WAITER));

        members.changeRole(s.id(), waiter.getId(), UserRoleEnum.OWNER, s.owner.getEmail());
        assertThat(role(waiter, s)).isEqualTo(UserRoleEnum.OWNER);

        // Promovido: administra e pode rebaixar quem o promoveu.
        members.changeRole(s.id(), s.owner.getId(), UserRoleEnum.WAITER, waiter.getEmail());
        assertThat(role(s.owner, s)).isEqualTo(UserRoleEnum.WAITER);
        assertThatThrownBy(() -> members.list(s.id(), s.owner.getEmail()))
                .isInstanceOf(ResponseStatusException.class);

        // Agora o promovido é o último OWNER.
        assertApiCode(() -> members.changeRole(s.id(), waiter.getId(), UserRoleEnum.WAITER, waiter.getEmail()),
                EstablishmentMemberService.CODE_LAST_OWNER);
        assertApiCode(() -> members.remove(s.id(), waiter.getId(), waiter.getEmail()),
                EstablishmentMemberService.CODE_LAST_OWNER);
        assertThat(ownerCount(s)).isEqualTo(1);
    }

    @Test
    void anEstablishmentWithoutEmployeesListsOnlyTheOwner() {
        Shop s = shop();
        assertThat(members.list(s.id(), s.owner.getEmail()))
                .extracting(EstablishmentMemberResponse::userId)
                .containsExactly(s.owner.getId());
    }

    @Test
    void ownersOfOneEstablishmentCannotTouchAnother() {
        Shop a = shop();
        Shop b = shop();
        UserModel waiterB = b.waiterViaJoinRequest("garcom-b");

        assertThatThrownBy(() -> members.list(b.id(), a.owner.getEmail()))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> members.remove(b.id(), waiterB.getId(), a.owner.getEmail()))
                .isInstanceOf(ResponseStatusException.class);
        // Com o id do próprio estabelecimento, o membro de B não é encontrado.
        assertApiCode(() -> members.changeRole(a.id(), waiterB.getId(), UserRoleEnum.OWNER, a.owner.getEmail()),
                EstablishmentMemberService.CODE_MEMBER_NOT_FOUND);

        assertThat(role(waiterB, b)).isEqualTo(UserRoleEnum.WAITER);
    }

    // ---------------------------------------------------------------------
    // Remoção
    // ---------------------------------------------------------------------

    @Test
    void removalDeletesTheLinkAndJoinRequestsButNeverTheAccount() {
        Shop s = shop();
        UserModel waiter = s.waiterViaJoinRequest("garcom");
        Shop other = shop();
        other.waiterViaJoinRequestFor(waiter); // o mesmo usuário em outro estabelecimento

        members.remove(s.id(), waiter.getId(), s.owner.getEmail());

        // Conta preservada, ainda ligada ao outro estabelecimento.
        assertThat(userRepository.findById(waiter.getId())).isPresent();
        assertThat(linkRepository.findByUser_IdAndEstablishment_Id(waiter.getId(), s.id())).isEmpty();
        assertThat(role(waiter, other)).isEqualTo(UserRoleEnum.WAITER);
        assertThat(requestsOf(waiter, s)).isEmpty();
        assertThat(requestsOf(waiter, other)).hasSize(1);

        // Já não acessa o estabelecimento.
        assertThatThrownBy(() -> accessService.requireMembership(waiter.getEmail(), s.id()))
                .isInstanceOf(ResponseStatusException.class);

        // O vínculo não volta pela rota legada (exige solicitação aceita).
        assertThatThrownBy(() -> establishmentService.setUserToEstablishment(
                waiter.getId(), s.id(), "WAITER", s.owner.getEmail()))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(linkRepository.findByUser_IdAndEstablishment_Id(waiter.getId(), s.id())).isEmpty();

        // Pode pedir entrada de novo pelo fluxo normal.
        EstablishmentJoinRequest again = joinRequests.create(s.id(), waiter.getEmail());
        assertThat(again.getStatus()).isEqualTo(JoinRequestStatus.PENDING);
    }

    @Test
    void anOwnerCanLeaveWhenAnotherOwnerRemains() {
        Shop s = shop();
        UserModel second = s.waiterViaJoinRequest("socio");
        members.changeRole(s.id(), second.getId(), UserRoleEnum.OWNER, s.owner.getEmail());

        members.remove(s.id(), s.owner.getId(), s.owner.getEmail());

        assertThat(userRepository.findById(s.owner.getId())).isPresent();
        assertThat(linkRepository.findByUser_IdAndEstablishment_Id(s.owner.getId(), s.id())).isEmpty();
        assertThat(ownerCount(s)).isEqualTo(1);
    }

    @Test
    void missingMembersAreNotFound() {
        Shop s = shop();
        UserModel stranger = user("estranho");

        assertApiCode(() -> members.remove(s.id(), stranger.getId(), s.owner.getEmail()),
                EstablishmentMemberService.CODE_MEMBER_NOT_FOUND);
        assertApiCode(() -> members.changeRole(s.id(), UUID.randomUUID(), UserRoleEnum.WAITER, s.owner.getEmail()),
                EstablishmentMemberService.CODE_MEMBER_NOT_FOUND);
    }

    // ---------------------------------------------------------------------
    // Concorrência
    // ---------------------------------------------------------------------

    @Test
    void simultaneousSelfDemotionsOfTheTwoOwnersLeaveExactlyOneOwner() throws Exception {
        for (int round = 0; round < 5; round++) {
            Shop s = shop();
            UserModel second = s.waiterViaJoinRequest("socio-" + round);
            members.changeRole(s.id(), second.getId(), UserRoleEnum.OWNER, s.owner.getEmail());

            List<Object> outcomes = race(
                    () -> members.changeRole(s.id(), s.owner.getId(), UserRoleEnum.WAITER, s.owner.getEmail()),
                    () -> members.changeRole(s.id(), second.getId(), UserRoleEnum.WAITER, second.getEmail()));

            assertThat(outcomes).filteredOn(o -> o instanceof EstablishmentMemberResponse).hasSize(1);
            assertThat(outcomes).filteredOn(o -> o instanceof ApiException a
                    && EstablishmentMemberService.CODE_LAST_OWNER.equals(a.getCode())).hasSize(1);
            assertThat(ownerCount(s)).isEqualTo(1);
        }
    }

    @Test
    void simultaneousMutualRemovalsOfTheTwoOwnersLeaveExactlyOneOwner() throws Exception {
        for (int round = 0; round < 5; round++) {
            Shop s = shop();
            UserModel second = s.waiterViaJoinRequest("socio-" + round);
            members.changeRole(s.id(), second.getId(), UserRoleEnum.OWNER, s.owner.getEmail());

            List<Object> outcomes = race(
                    () -> { members.remove(s.id(), second.getId(), s.owner.getEmail()); return "removed"; },
                    () -> { members.remove(s.id(), s.owner.getId(), second.getEmail()); return "removed"; });

            // O segundo a obter o lock já não é OWNER (ou já não é membro): 403.
            assertThat(outcomes).filteredOn("removed"::equals).hasSize(1);
            assertThat(outcomes).filteredOn(o -> o instanceof ResponseStatusException).hasSize(1);
            assertThat(ownerCount(s)).isEqualTo(1);
            assertThat(linkRepository.findMembers(s.id())).hasSize(1);
        }
    }

    // ---------------------------------------------------------------------
    // Auxiliares
    // ---------------------------------------------------------------------

    /** Executa as duas chamadas ao mesmo tempo; devolve o retorno ou a exceção de cada uma. */
    private static List<Object> race(Callable<Object> first, Callable<Object> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> call : List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return call.call();
                    } catch (RuntimeException e) {
                        return e;
                    }
                }));
            }
            start.countDown();
            List<Object> outcomes = new ArrayList<>();
            for (Future<Object> future : futures) {
                outcomes.add(future.get());
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    private static void assertApiCode(Runnable call, String code) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo(code));
    }

    private UserRoleEnum role(UserModel user, Shop s) {
        return linkRepository.findByUser_IdAndEstablishment_Id(user.getId(), s.id())
                .map(UserEstablishment::getRole).orElse(null);
    }

    private long ownerCount(Shop s) {
        return linkRepository.countActiveByEstablishmentAndRole(s.id(), UserRoleEnum.OWNER);
    }

    private List<EstablishmentJoinRequest> requestsOf(UserModel user, Shop s) {
        return joinRequestRepository.findByEstablishmentIdAndUserIdIn(s.id(), List.of(user.getId()));
    }

    private UserModel user(String name) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UserModel user = new UserModel();
        user.setName(name);
        user.setEmail(name + "-" + suffix + "@test.com");
        user.setPassword("not-used");
        user.setRole(UserRoleEnum.USER);
        return userRepository.save(user);
    }

    private Shop shop() {
        Establishment e = new Establishment();
        e.setName("Bar " + UUID.randomUUID().toString().substring(0, 8));
        e.setDefaultServiceFeePercentage(BigDecimal.TEN);
        Shop s = new Shop();
        s.establishment = establishmentRepository.save(e);
        s.owner = user("dono");

        UserEstablishment link = new UserEstablishment();
        link.setUser(s.owner);
        link.setEstablishment(s.establishment);
        link.setRole(UserRoleEnum.OWNER);
        linkRepository.save(link);
        return s;
    }

    class Shop {
        Establishment establishment;
        UserModel owner;

        UUID id() {
            return establishment.getId();
        }

        /** Novo usuário que entra pelo fluxo real: solicitação e aceite do OWNER. */
        UserModel waiterViaJoinRequest(String name) {
            return waiterViaJoinRequestFor(user(name));
        }

        UserModel waiterViaJoinRequestFor(UserModel user) {
            EstablishmentJoinRequest request = joinRequests.create(id(), user.getEmail());
            joinRequests.updateStatus(request.getId(), JoinRequestStatus.ACCEPTED, owner.getEmail());
            return user;
        }
    }
}
