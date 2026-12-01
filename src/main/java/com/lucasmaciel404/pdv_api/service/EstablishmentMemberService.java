package com.lucasmaciel404.pdv_api.service;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.response.EstablishmentMemberResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentJoinRequestRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Gestão dos membros (vínculos) de um estabelecimento. Somente OWNER.
 *
 * <ul>
 *   <li>Papéis atribuíveis: OWNER, WAITER e KITCHEN (somente a operação da
 *       cozinha). O estabelecimento pode ter mais de
 *       um OWNER, mas sempre precisa manter ao menos um OWNER com a conta
 *       ativa: rebaixar ou remover o último responde 409 {@code LAST_OWNER}.</li>
 *   <li>Remover apaga só o vínculo (e as solicitações de entrada do usuário
 *       nesse estabelecimento, para que o vínculo não seja recriado por um
 *       aceite antigo). A conta do usuário nunca é apagada.</li>
 *   <li>Alterações travam o estabelecimento ({@code SELECT ... FOR UPDATE})
 *       antes de ler os vínculos: duas operações simultâneas são
 *       serializadas e a segunda vê o resultado da primeira.</li>
 *   <li>Não exige assinatura operacional: tirar o acesso de alguém continua
 *       possível em {@code RESTRICTED}, como decidir solicitações de entrada.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class EstablishmentMemberService {

    public static final String CODE_MEMBER_NOT_FOUND = "MEMBER_NOT_FOUND";
    public static final String CODE_LAST_OWNER = "LAST_OWNER";
    public static final String CODE_INVALID_ROLE = "INVALID_ROLE";

    /** Papéis que um vínculo pode receber por esta gestão. */
    public static final Set<UserRoleEnum> ASSIGNABLE_ROLES =
            Set.of(UserRoleEnum.OWNER, UserRoleEnum.WAITER, UserRoleEnum.KITCHEN);

    private static final Comparator<UserEstablishment> MEMBER_ORDER = Comparator
            .comparingInt((UserEstablishment link) -> rank(link.getRole()))
            .thenComparing(link -> link.getUser().getName(), Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
            .thenComparing(link -> link.getUser().getId());

    private final AccessService accessService;
    private final EstablishmentRepository establishmentRepository;
    private final UserEstablishmentRepository linkRepository;
    private final EstablishmentJoinRequestRepository joinRequestRepository;

    /** Membros do estabelecimento: OWNERs, WAITERs e KITCHENs, por nome. */
    @Transactional(readOnly = true)
    public List<EstablishmentMemberResponse> list(UUID establishmentId, String email) {
        accessService.requireOwner(email, establishmentId);

        return linkRepository.findMembers(establishmentId).stream()
                .sorted(MEMBER_ORDER)
                .map(EstablishmentMemberService::toResponse)
                .toList();
    }

    /** Altera o papel de um membro. Mesmo papel: nada muda (idempotente). */
    @Transactional
    public EstablishmentMemberResponse changeRole(
            UUID establishmentId,
            UUID userId,
            UserRoleEnum role,
            String email
    ) {
        if (role == null || !ASSIGNABLE_ROLES.contains(role)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CODE_INVALID_ROLE,
                    "Papel inválido. Use OWNER, WAITER ou KITCHEN.");
        }

        UserEstablishment target = lockAndFindMember(establishmentId, userId, email);

        if (target.getRole() == role) {
            return toResponse(target);
        }

        if (target.getRole() == UserRoleEnum.OWNER) {
            requireAnotherActiveOwner(establishmentId, target);
        }

        target.setRole(role);
        return toResponse(linkRepository.save(target));
    }

    /** Remove o vínculo do membro com o estabelecimento. A conta continua existindo. */
    @Transactional
    public void remove(UUID establishmentId, UUID userId, String email) {
        UserEstablishment target = lockAndFindMember(establishmentId, userId, email);

        if (target.getRole() == UserRoleEnum.OWNER) {
            requireAnotherActiveOwner(establishmentId, target);
        }

        linkRepository.delete(target);
        joinRequestRepository.deleteByEstablishmentIdAndUserId(establishmentId, userId);
    }

    // ---------------------------------------------------------------------

    /**
     * Trava o estabelecimento e só então confere o OWNER e busca o vínculo
     * alvo, para que ambos reflitam o estado depois do lock.
     */
    private UserEstablishment lockAndFindMember(UUID establishmentId, UUID userId, String email) {
        UserModel requester = accessService.requireAuthenticatedUser(email);

        // Pré-checagem com exists (não deixa o vínculo em cache na transação):
        // quem não é OWNER recebe 403 sem chegar a travar o estabelecimento.
        // Estabelecimento inexistente também cai aqui (403, sem revelar o id).
        if (!linkRepository.existsByUser_IdAndEstablishment_IdAndRole(
                requester.getId(), establishmentId, UserRoleEnum.OWNER)) {
            accessService.requireOwner(email, establishmentId);
        }

        establishmentRepository.lockById(establishmentId);

        // Reconfere com o estado depois do lock: outra operação pode ter
        // acabado de rebaixar ou remover quem está pedindo.
        accessService.requireOwner(email, establishmentId);

        return linkRepository.findByUser_IdAndEstablishment_Id(userId, establishmentId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, CODE_MEMBER_NOT_FOUND,
                        "Membro não encontrado neste estabelecimento."));
    }

    /**
     * O vínculo alvo é OWNER: deve restar outro OWNER com conta ativa depois
     * da operação. Contado com o estabelecimento travado.
     */
    private void requireAnotherActiveOwner(UUID establishmentId, UserEstablishment target) {
        long activeOwners = linkRepository.countActiveByEstablishmentAndRole(establishmentId, UserRoleEnum.OWNER);
        boolean targetCounts = Boolean.TRUE.equals(target.getUser().getActive());
        long remaining = targetCounts ? activeOwners - 1 : activeOwners;

        if (remaining < 1) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_LAST_OWNER,
                    "O estabelecimento precisa manter ao menos um proprietário (OWNER) ativo.");
        }
    }

    private static int rank(UserRoleEnum role) {
        return switch (role) {
            case OWNER -> 0;
            case WAITER -> 1;
            case KITCHEN -> 2;
            case USER -> 3;
        };
    }

    private static EstablishmentMemberResponse toResponse(UserEstablishment link) {
        UserModel user = link.getUser();
        return new EstablishmentMemberResponse(
                user.getId(),
                user.getName(),
                user.getEmail(),
                link.getRole(),
                Boolean.TRUE.equals(user.getActive())
        );
    }
}
