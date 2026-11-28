package com.lucasmaciel404.pdv_api.service;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.service.subscription.StripeSubscriptionSyncService;
import com.lucasmaciel404.pdv_api.service.subscription.SubscriptionPolicy;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import jakarta.persistence.EntityNotFoundException;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class EstablishmentService {

    public static final String CODE_SUBSCRIPTION_REQUIRED = "SUBSCRIPTION_REQUIRED";

    private final EstablishmentRepository establishmentRepository;
    private final UserEstablishmentRepository userEstablishmentRepository;
    private final UserRepository userRepository;
    private final EstablishmentJoinRequestService joinRequestService;
    private final AccessService accessService;
    private final EstablishmentSubscriptionRepository subscriptionRepository;
    private final StripeSubscriptionSyncService subscriptionSync;
    private final Clock clock;

    /**
     * Cria o estabelecimento e o vínculo OWNER do usuário autenticado na
     * mesma transação. O id enviado no corpo é ignorado, para que um cliente
     * não consiga sobrescrever um estabelecimento existente.
     */
    @Transactional
    public Establishment create(Establishment requestData, String email) {
        UserModel user = accessService.requireAuthenticatedUser(email);

        // Somente uma assinatura pendente operacional (feita antes do primeiro
        // estabelecimento) autoriza a criação. O indicador antigo do usuário
        // não é mais usado para autorização.
        Instant now = Instant.now(clock);
        boolean pendingOperational = subscriptionRepository
                .findByOwnerUser_IdAndEstablishmentIsNull(user.getId()).stream()
                .anyMatch(s -> SubscriptionPolicy.evaluate(s, now).operational());

        if (!pendingOperational) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    CODE_SUBSCRIPTION_REQUIRED,
                    "Para criar um estabelecimento, conclua antes a assinatura."
            );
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

        // A assinatura pendente única do dono passa a pertencer a este estabelecimento.
        subscriptionSync.attachPendingTo(user, saved);

        return saved;
    }

    /** Busca do fluxo de entrada: somente estabelecimentos ativos. */
    public List<Establishment> findAllActive() {
        return establishmentRepository.findByActiveTrueOrderByNameAsc();
    }

    public Establishment findById(UUID id) {
        return establishmentRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Estabelecimento não encontrado"));
    }

    /** Estabelecimento para quem tem vínculo com ele (OWNER ou WAITER). */
    public Establishment findForMember(UUID id, String email) {
        Establishment establishment = findById(id);
        accessService.requireMembership(email, id);
        return establishment;
    }

    /** O próprio usuário ou o OWNER do estabelecimento; os demais recebem 403. */
    public void requireSelfOrOwner(UUID userId, UUID establishmentId, String email) {
        UserModel requester = accessService.requireAuthenticatedUser(email);
        if (!requester.getId().equals(userId)) {
            accessService.requireOwner(email, establishmentId);
        }
    }

    /** {@code active} nulo mantém o valor atual. */
    @Transactional
    public Establishment update(UUID id, Establishment updatedData, String email) {
        accessService.requireOwner(email, id);

        Establishment establishment = findById(id);

        establishment.setName(updatedData.getName());
        if (updatedData.getActive() != null) {
            establishment.setActive(updatedData.getActive());
        }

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
     *   <li>WAITER: exige solicitação de entrada aceita. Se o usuário já é
     *   WAITER (o aceite cria o vínculo), confirma sem duplicar; se tem outro
     *   papel, recusa.</li>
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

        Optional<UserEstablishment> existingLink = userEstablishmentRepository
                .findByUser_IdAndEstablishment_Id(userId, establishmentId);

        if (existingLink.isPresent()) {
            // Aceitar a solicitação já cria o vínculo WAITER. A chamada
            // seguinte do Mobile para esta rota é confirmada sem duplicar.
            if (existingLink.get().getRole() == UserRoleEnum.WAITER) {
                return existingLink.get();
            }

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

    /**
     * Mantém o contrato legado de GET /establishments/user/{userId}, que
     * devolve um único vínculo, sem escolher um estabelecimento por conta
     * própria. Só o próprio usuário pode consultar os seus vínculos.
     * <ul>
     *   <li>com o header de contexto: devolve o vínculo com esse estabelecimento;</li>
     *   <li>sem o header e com um único vínculo: devolve esse vínculo;</li>
     *   <li>sem o header e com vários vínculos: 400 ESTABLISHMENT_CONTEXT_REQUIRED.</li>
     * </ul>
     */
    public UserEstablishment getEstablishWithUserId(
            UUID userId,
            String requesterEmail,
            String establishmentHeader
    ) {
        UserModel requester = accessService.requireAuthenticatedUser(requesterEmail);

        if (!requester.getId().equals(userId)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Você só pode consultar o próprio vínculo"
            );
        }

        List<UserEstablishment> links =
                userEstablishmentRepository.findAllByUser_Id(userId);

        if (links.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Usuário não possui vínculo com um estabelecimento"
            );
        }

        if (establishmentHeader != null && !establishmentHeader.isBlank()) {
            UUID establishmentId = parseEstablishmentId(establishmentHeader);

            return links.stream()
                    .filter(link -> link.getEstablishment().getId().equals(establishmentId))
                    .findFirst()
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Usuário não possui vínculo com este estabelecimento"
                    ));
        }

        if (links.size() > 1) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    EstablishmentContextResolver.CODE_CONTEXT_REQUIRED,
                    "Informe o estabelecimento no header "
                            + EstablishmentContextResolver.HEADER
            );
        }

        return links.get(0);
    }

    private UUID parseEstablishmentId(String value) {
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException e) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    EstablishmentContextResolver.CODE_INVALID_ESTABLISHMENT_ID,
                    "O header " + EstablishmentContextResolver.HEADER
                            + " deve conter um UUID válido"
            );
        }
    }
}