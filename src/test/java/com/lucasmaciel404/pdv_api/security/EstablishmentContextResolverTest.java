package com.lucasmaciel404.pdv_api.security;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EstablishmentContextResolverTest {

    private UserEstablishmentRepository userEstablishmentRepository;
    private EstablishmentContextResolver resolver;
    private UserModel user;

    private final UUID establishmentA = UUID.randomUUID();
    private final UUID establishmentB = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        UserRepository userRepository = mock(UserRepository.class);
        userEstablishmentRepository = mock(UserEstablishmentRepository.class);
        resolver = new EstablishmentContextResolver(
                com.lucasmaciel404.pdv_api.support.TestAccess.accessService(userRepository, userEstablishmentRepository),
                userEstablishmentRepository
        );

        user = new UserModel();
        user.setId(UUID.randomUUID());
        user.setEmail("user@test.com");
        user.setActive(true);
        when(userRepository.findByEmail("user@test.com")).thenReturn(Optional.of(user));
    }

    @Test
    void singleMembershipIsUsedWithoutHeader() {
        UserEstablishment onlyLink = link(establishmentA, UserRoleEnum.OWNER);
        when(userEstablishmentRepository.findAllByUser_Id(user.getId()))
                .thenReturn(List.of(onlyLink));

        assertThat(resolver.resolve("user@test.com", null)).isSameAs(onlyLink);
        assertThat(resolver.resolve("user@test.com", "  ")).isSameAs(onlyLink);
    }

    @Test
    void severalMembershipsWithoutHeaderRequireContext() {
        when(userEstablishmentRepository.findAllByUser_Id(user.getId()))
                .thenReturn(List.of(
                        link(establishmentA, UserRoleEnum.OWNER),
                        link(establishmentB, UserRoleEnum.WAITER)
                ));

        assertApiError(
                () -> resolver.resolve("user@test.com", null),
                HttpStatus.BAD_REQUEST,
                EstablishmentContextResolver.CODE_CONTEXT_REQUIRED
        );
    }

    @Test
    void noMembershipIsForbidden() {
        when(userEstablishmentRepository.findAllByUser_Id(user.getId())).thenReturn(List.of());

        assertApiError(
                () -> resolver.resolve("user@test.com", null),
                HttpStatus.FORBIDDEN,
                EstablishmentContextResolver.CODE_MEMBERSHIP_REQUIRED
        );
    }

    @Test
    void headerSelectsTheMatchingMembership() {
        UserEstablishment linkB = link(establishmentB, UserRoleEnum.WAITER);
        when(userEstablishmentRepository.findByUser_IdAndEstablishment_Id(user.getId(), establishmentB))
                .thenReturn(Optional.of(linkB));

        assertThat(resolver.resolve("user@test.com", establishmentB.toString())).isSameAs(linkB);
        verify(userEstablishmentRepository, never()).findAllByUser_Id(any());
    }

    @Test
    void headerForEstablishmentWithoutMembershipIsForbidden() {
        when(userEstablishmentRepository.findByUser_IdAndEstablishment_Id(user.getId(), establishmentB))
                .thenReturn(Optional.empty());

        assertApiError(
                () -> resolver.resolve("user@test.com", establishmentB.toString()),
                HttpStatus.FORBIDDEN,
                EstablishmentContextResolver.CODE_MEMBERSHIP_REQUIRED
        );
    }

    @Test
    void malformedHeaderIsBadRequest() {
        assertApiError(
                () -> resolver.resolve("user@test.com", "not-a-uuid"),
                HttpStatus.BAD_REQUEST,
                EstablishmentContextResolver.CODE_INVALID_ESTABLISHMENT_ID
        );
    }

    private UserEstablishment link(UUID establishmentId, UserRoleEnum role) {
        Establishment establishment = new Establishment();
        establishment.setId(establishmentId);

        UserEstablishment link = new UserEstablishment();
        link.setUser(user);
        link.setEstablishment(establishment);
        link.setRole(role);
        return link;
    }

    private static void assertApiError(Runnable call, HttpStatus status, String code) {
        assertThatThrownBy(call::run)
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException error = (ApiException) e;
                    assertThat(error.getStatus()).isEqualTo(status);
                    assertThat(error.getCode()).isEqualTo(code);
                });
    }
}
