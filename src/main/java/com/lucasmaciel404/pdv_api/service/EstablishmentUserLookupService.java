package com.lucasmaciel404.pdv_api.service;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.response.UserSummaryResponse;
import com.lucasmaciel404.pdv_api.model.EstablishmentJoinRequest;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.repository.EstablishmentJoinRequestRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Consulta de dados básicos (nome e e-mail) de usuários, restrita ao OWNER e
 * aos usuários relacionados ao estabelecimento selecionado: quem tem
 * solicitação de entrada ou vínculo com ele. Ids sem relação são omitidos.
 */
@Service
@RequiredArgsConstructor
public class EstablishmentUserLookupService {

    private final EstablishmentContextResolver contextResolver;
    private final EstablishmentJoinRequestRepository joinRequestRepository;
    private final UserEstablishmentRepository userEstablishmentRepository;
    private final UserRepository userRepository;

    @Transactional(readOnly = true)
    public List<UserSummaryResponse> findRelatedUsers(
            List<UUID> ids,
            String email,
            String establishmentHeader
    ) {
        UserEstablishment link = contextResolver.resolve(email, establishmentHeader);

        if (link.getRole() != UserRoleEnum.OWNER) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Somente o proprietário pode consultar usuários"
            );
        }

        if (ids == null || ids.isEmpty()) {
            return List.of();
        }

        Set<UUID> requested = new HashSet<>(ids);
        requested.remove(null);
        UUID establishmentId = link.getEstablishment().getId();

        Set<UUID> related = new HashSet<>();
        joinRequestRepository
                .findByEstablishmentIdAndUserIdIn(establishmentId, requested)
                .stream()
                .map(EstablishmentJoinRequest::getUserId)
                .forEach(related::add);
        userEstablishmentRepository
                .findAllByEstablishment_IdAndUser_IdIn(establishmentId, requested)
                .stream()
                .map(membership -> membership.getUser().getId())
                .forEach(related::add);

        related.retainAll(requested);
        related.removeIf(Objects::isNull);

        if (related.isEmpty()) {
            return List.of();
        }

        return userRepository.findAllById(related)
                .stream()
                .map(user -> new UserSummaryResponse(
                        user.getId(),
                        user.getName(),
                        user.getEmail()
                ))
                .toList();
    }
}
