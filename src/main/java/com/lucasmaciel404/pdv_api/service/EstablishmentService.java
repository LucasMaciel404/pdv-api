package com.lucasmaciel404.pdv_api.service;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class EstablishmentService {

    private final EstablishmentRepository establishmentRepository;
    private final UserEstablishmentRepository userEstablishmentRepository;
    private final UserRepository userRepository;
    private final EstablishmentJoinRequestService joinRequestService;
    private final AccessService accessService;

    /**
     * Cria o estabelecimento e o vínculo OWNER do usuário autenticado na
     * mesma transação. O id enviado no corpo é ignorado, para que um cliente
     * não consiga sobrescrever um estabelecimento existente.
     */
    @Transactional
    public Establishment create(Establishment requestData, String email) {
        UserModel user = accessService.requireAuthenticatedUser(email);

        if (!Boolean.TRUE.equals(user.getSubscriptionActive())) {
            return null;
        }

        Establishment establishment = new Establishment();
        establishment.setName(requestData.getName());
        establishment.setDefaultServiceFeePercentage(
                requestData.getDefaultServiceFeePercentage()
        );
        establishment.setActive(true);

        Establishment saved = establishmentRepository.save(establishment);

        UserEstablishment ownerLink = new UserEstablishment();
        ownerLink.setUser(user);
        ownerLink.setEstablishment(saved);
        ownerLink.setRole(UserRoleEnum.OWNER);
        userEstablishmentRepository.save(ownerLink);

        return saved;
    }

    public List<Establishment> findAll() {
        return establishmentRepository.findAll();
    }

    public Establishment findById(UUID id) {
        return establishmentRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Establishment not found"));
    }

    @Transactional
    public Establishment update(UUID id, Establishment updatedData, String email) {
        accessService.requireOwner(email, id);

        Establishment establishment = findById(id);

        establishment.setName(updatedData.getName());
        establishment.setActive(updatedData.getActive());

        return establishmentRepository.save(establishment);
    }

    @Transactional
    public void delete(UUID id, String email) {
        accessService.requireOwner(email, id);

        Establishment establishment = findById(id);

        establishment.setActive(false);

        establishmentRepository.save(establishment);
    }

    /**
     * Somente o OWNER do estabelecimento pode usar esta rota.
     * <ul>
     *   <li>OWNER: aceito apenas como confirmação idempotente do próprio
     *   vínculo (compatibilidade com o fluxo atual do Mobile). Ninguém recebe
     *   o papel OWNER por aqui.</li>
     *   <li>WAITER: exige solicitação de entrada aceita e que o usuário ainda
     *   não tenha vínculo com o estabelecimento.</li>
     *   <li>Qualquer outro papel é recusado.</li>
     * </ul>
     */
    @Transactional
    public UserEstablishment setUserToEstablishment(
            UUID userId,
            UUID establishmentId,
            String role,
            String requesterEmail
    ) {
        UserEstablishment requesterLink =
                accessService.requireOwner(requesterEmail, establishmentId);

        UserRoleEnum userRole = parseRole(role);

        if (userRole == UserRoleEnum.OWNER) {
            if (requesterLink.getUser().getId().equals(userId)) {
                return requesterLink;
            }

            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "O papel OWNER não pode ser atribuído por esta rota"
            );
        }

        if (userRole != UserRoleEnum.WAITER) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Somente o papel WAITER pode ser atribuído por esta rota"
            );
        }

        UserModel user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Usuário não encontrado"
                ));

        boolean requestAccepted =
                joinRequestService.hasAcceptedRequest(establishmentId, userId);

        if (!requestAccepted) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "É necessária uma solicitação de entrada aceita para o papel WAITER"
            );
        }

        boolean alreadyLinked = userEstablishmentRepository
                .findByUser_IdAndEstablishment_Id(userId, establishmentId)
                .isPresent();

        if (alreadyLinked) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "O usuário já possui vínculo com este estabelecimento"
            );
        }

        UserEstablishment userEstablishment = new UserEstablishment();
        userEstablishment.setUser(user);
        userEstablishment.setEstablishment(requesterLink.getEstablishment());
        userEstablishment.setRole(UserRoleEnum.WAITER);

        return userEstablishmentRepository.save(userEstablishment);
    }

    private UserRoleEnum parseRole(String role) {
        try {
            return UserRoleEnum.valueOf(role);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Papel de usuário inválido"
            );
        }
    }

    public UserEstablishment getEstablishWithUserId(UUID userId) {
        return userEstablishmentRepository
                .findByUserId(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));
    }
}