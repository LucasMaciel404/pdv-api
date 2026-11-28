package com.lucasmaciel404.pdv_api.service;

import com.lucasmaciel404.pdv_api.dto.enums.model.JoinRequestStatus;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.EstablishmentJoinRequest;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentJoinRequestRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Solicitações de entrada em estabelecimentos.
 *
 * <ul>
 *   <li>Quem solicita é sempre o usuário autenticado.</li>
 *   <li>Só o OWNER do estabelecimento lista, aceita ou rejeita.</li>
 *   <li>Aceitar cria o vínculo WAITER na mesma transação. Repetir a mesma
 *   decisão é idempotente e nunca duplica o vínculo.</li>
 *   <li>Uma solicitação já decidida não muda de decisão.</li>
 *   <li>O próprio usuário consulta as suas solicitações e cancela as suas
 *   pendentes. Sem um status CANCELED no banco, cancelar remove a
 *   solicitação pendente.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class EstablishmentJoinRequestService {

    public static final String CODE_PENDING_EXISTS = "JOIN_REQUEST_PENDING_EXISTS";
    public static final String CODE_ALREADY_MEMBER = "ALREADY_MEMBER";
    public static final String CODE_ALREADY_DECIDED = "JOIN_REQUEST_ALREADY_DECIDED";
    public static final String CODE_NOT_PENDING = "JOIN_REQUEST_NOT_PENDING";

    private final EstablishmentJoinRequestRepository repository;
    private final EstablishmentRepository establishmentRepository;
    private final UserEstablishmentRepository userEstablishmentRepository;
    private final UserRepository userRepository;
    private final AccessService accessService;

    @Transactional
    public EstablishmentJoinRequest create(UUID establishmentId, String email) {
        UserModel user = accessService.requireAuthenticatedUser(email);

        if (establishmentId == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Informe o estabelecimento."
            );
        }

        if (establishmentRepository.findById(establishmentId).isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Estabelecimento não encontrado"
            );
        }

        if (userEstablishmentRepository
                .findByUser_IdAndEstablishment_Id(user.getId(), establishmentId)
                .isPresent()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    CODE_ALREADY_MEMBER,
                    "Você já possui vínculo com este estabelecimento."
            );
        }

        boolean alreadyRequested =
                repository.existsByEstablishmentIdAndUserIdAndStatus(
                        establishmentId,
                        user.getId(),
                        JoinRequestStatus.PENDING
                );

        if (alreadyRequested) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    CODE_PENDING_EXISTS,
                    "Já existe uma solicitação pendente para este estabelecimento."
            );
        }

        EstablishmentJoinRequest request = new EstablishmentJoinRequest();
        request.setEstablishmentId(establishmentId);
        request.setUserId(user.getId());
        request.setStatus(JoinRequestStatus.PENDING);

        return repository.save(request);
    }

    @Transactional(readOnly = true)
    public List<EstablishmentJoinRequest> findByEstablishment(
            UUID establishmentId,
            String email
    ) {
        accessService.requireOwner(email, establishmentId);
        return repository.findByEstablishmentId(establishmentId);
    }

    @Transactional(readOnly = true)
    public List<EstablishmentJoinRequest> findPendingByEstablishment(
            UUID establishmentId,
            String email
    ) {
        accessService.requireOwner(email, establishmentId);
        return repository.findByEstablishmentIdAndStatus(
                establishmentId,
                JoinRequestStatus.PENDING
        );
    }

    @Transactional(readOnly = true)
    public List<EstablishmentJoinRequest> findMine(String email) {
        UserModel user = accessService.requireAuthenticatedUser(email);
        return repository.findByUserId(user.getId());
    }

    @Transactional
    public EstablishmentJoinRequest updateStatus(
            UUID requestId,
            JoinRequestStatus status,
            String email
    ) {
        if (status == null || status == JoinRequestStatus.PENDING) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "O status deve ser ACCEPTED ou REJECTED."
            );
        }

        EstablishmentJoinRequest request = repository.findById(requestId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Solicitação não encontrada."
                ));

        UserEstablishment ownerLink =
                accessService.requireOwner(email, request.getEstablishmentId());

        if (request.getStatus() == status) {
            // Repetição da mesma decisão: idempotente.
            if (status == JoinRequestStatus.ACCEPTED) {
                ensureWaiterLink(request, ownerLink);
            }
            return request;
        }

        if (request.getStatus() != JoinRequestStatus.PENDING) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    CODE_ALREADY_DECIDED,
                    "Esta solicitação já foi decidida."
            );
        }

        if (status == JoinRequestStatus.ACCEPTED) {
            ensureWaiterLink(request, ownerLink);
        }

        request.setStatus(status);
        return repository.save(request);
    }

    @Transactional
    public void cancel(UUID requestId, String email) {
        UserModel user = accessService.requireAuthenticatedUser(email);

        EstablishmentJoinRequest request = repository.findById(requestId)
                .filter(r -> r.getUserId().equals(user.getId()))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Solicitação não encontrada."
                ));

        if (request.getStatus() != JoinRequestStatus.PENDING) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    CODE_NOT_PENDING,
                    "Somente solicitações pendentes podem ser canceladas."
            );
        }

        repository.delete(request);
    }

    @Transactional(readOnly = true)
    public boolean hasAcceptedRequest(
            UUID establishmentId,
            UUID userId
    ) {
        return repository.existsByEstablishmentIdAndUserIdAndStatus(
                establishmentId,
                userId,
                JoinRequestStatus.ACCEPTED
        );
    }

    /**
     * Garante exatamente um vínculo WAITER para quem fez a solicitação. Se o
     * usuário já é WAITER, não cria outro. Se tem outro papel, recusa.
     * A restrição única (user_id, establishment_id) do banco impede
     * duplicação mesmo em aprovações simultâneas.
     */
    private void ensureWaiterLink(
            EstablishmentJoinRequest request,
            UserEstablishment ownerLink
    ) {
        Optional<UserEstablishment> existing = userEstablishmentRepository
                .findByUser_IdAndEstablishment_Id(
                        request.getUserId(),
                        request.getEstablishmentId()
                );

        if (existing.isPresent()) {
            if (existing.get().getRole() == UserRoleEnum.WAITER) {
                return;
            }

            throw new ApiException(
                    HttpStatus.CONFLICT,
                    CODE_ALREADY_MEMBER,
                    "O usuário já possui outro vínculo com este estabelecimento."
            );
        }

        UserModel user = userRepository.findById(request.getUserId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Usuário não encontrado"
                ));

        UserEstablishment link = new UserEstablishment();
        link.setUser(user);
        link.setEstablishment(ownerLink.getEstablishment());
        link.setRole(UserRoleEnum.WAITER);
        userEstablishmentRepository.save(link);
    }
}
