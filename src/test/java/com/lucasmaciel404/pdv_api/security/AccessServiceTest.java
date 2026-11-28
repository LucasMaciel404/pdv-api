package com.lucasmaciel404.pdv_api.security;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccessServiceTest {

    private UserRepository userRepository;
    private UserEstablishmentRepository userEstablishmentRepository;
    private AccessService accessService;

    private final UUID establishmentId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        userEstablishmentRepository = mock(UserEstablishmentRepository.class);
        accessService = com.lucasmaciel404.pdv_api.support.TestAccess.accessService(userRepository, userEstablishmentRepository);
    }

    @Test
    void unknownAuthenticatedUserIsUnauthorized() {
        when(userRepository.findByEmail("ghost@test.com")).thenReturn(Optional.empty());

        assertStatus(
                () -> accessService.requireAuthenticatedUser("ghost@test.com"),
                HttpStatus.UNAUTHORIZED
        );
    }

    @Test
    void inactiveUserIsForbidden() {
        UserModel user = user("inactive@test.com");
        user.setActive(false);
        when(userRepository.findByEmail("inactive@test.com")).thenReturn(Optional.of(user));

        assertStatus(
                () -> accessService.requireAuthenticatedUser("inactive@test.com"),
                HttpStatus.FORBIDDEN
        );
    }

    @Test
    void userWithoutMembershipIsForbidden() {
        UserModel user = user("outsider@test.com");
        when(userRepository.findByEmail("outsider@test.com")).thenReturn(Optional.of(user));
        when(userEstablishmentRepository.findByUser_IdAndEstablishment_Id(user.getId(), establishmentId))
                .thenReturn(Optional.empty());

        assertStatus(
                () -> accessService.requireOwner("outsider@test.com", establishmentId),
                HttpStatus.FORBIDDEN
        );
    }

    @Test
    void waiterIsNotOwner() {
        UserModel user = user("waiter@test.com");
        when(userRepository.findByEmail("waiter@test.com")).thenReturn(Optional.of(user));
        when(userEstablishmentRepository.findByUser_IdAndEstablishment_Id(user.getId(), establishmentId))
                .thenReturn(Optional.of(link(user, UserRoleEnum.WAITER)));

        assertStatus(
                () -> accessService.requireOwner("waiter@test.com", establishmentId),
                HttpStatus.FORBIDDEN
        );
    }

    @Test
    void ownerIsGrantedAndMembershipIsReturned() {
        UserModel user = user("owner@test.com");
        UserEstablishment ownerLink = link(user, UserRoleEnum.OWNER);
        when(userRepository.findByEmail("owner@test.com")).thenReturn(Optional.of(user));
        when(userEstablishmentRepository.findByUser_IdAndEstablishment_Id(user.getId(), establishmentId))
                .thenReturn(Optional.of(ownerLink));

        assertThat(accessService.requireOwner("owner@test.com", establishmentId))
                .isSameAs(ownerLink);
    }

    private UserModel user(String email) {
        UserModel user = new UserModel();
        user.setId(UUID.randomUUID());
        user.setEmail(email);
        user.setActive(true);
        return user;
    }

    private UserEstablishment link(UserModel user, UserRoleEnum role) {
        Establishment establishment = new Establishment();
        establishment.setId(establishmentId);

        UserEstablishment link = new UserEstablishment();
        link.setUser(user);
        link.setEstablishment(establishment);
        link.setRole(role);
        return link;
    }

    private static void assertStatus(Runnable call, HttpStatus expected) {
        assertThatThrownBy(call::run)
                .satisfies(e -> {
                    HttpStatusCode status = e instanceof ApiException api
                            ? api.getStatus()
                            : ((ResponseStatusException) e).getStatusCode();
                    assertThat(status).isEqualTo(expected);
                });
    }
}
