package com.lucasmaciel404.pdv_api.service.kitchen;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.response.KitchenResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.exception.ErrorCodes;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.KitchenModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.KitchenRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * Cozinha do estabelecimento: no máximo uma, criada pelo OWNER.
 *
 * <ul>
 *   <li>Criar: somente OWNER, com assinatura operacional (cadastro). O
 *       estabelecimento é travado antes da verificação, e o índice único
 *       {@code uk_kitchens_establishment} garante a regra no banco: uma
 *       segunda criação responde 409 {@code KITCHEN_ALREADY_EXISTS}.</li>
 *   <li>Consultar: OWNER, WAITER e KITCHEN (o garçom só precisa saber se a
 *       cozinha existe). Sem cozinha: 404 {@code KITCHEN_NOT_FOUND}; o
 *       estabelecimento continua funcionando como antes.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class KitchenService {

    public static final String CODE_KITCHEN_ALREADY_EXISTS = "KITCHEN_ALREADY_EXISTS";
    public static final String CODE_KITCHEN_NOT_FOUND = "KITCHEN_NOT_FOUND";

    static final String DEFAULT_NAME = "Cozinha";

    /** Papéis que operam a fila da cozinha. */
    public static final Set<UserRoleEnum> KITCHEN_OPERATORS = EnumSet.of(UserRoleEnum.OWNER, UserRoleEnum.KITCHEN);

    private static final Set<UserRoleEnum> KITCHEN_READERS =
            EnumSet.of(UserRoleEnum.OWNER, UserRoleEnum.WAITER, UserRoleEnum.KITCHEN);

    private final AccessService accessService;
    private final EstablishmentRepository establishmentRepository;
    private final KitchenRepository kitchenRepository;
    private final Clock clock;

    @Transactional
    public KitchenResponse create(UUID establishmentId, String name, String email) {
        UserEstablishment link = accessService.requireOwner(email, establishmentId);
        accessService.requireOperational(establishmentId);

        // Serializa criações simultâneas no mesmo estabelecimento.
        Establishment establishment = establishmentRepository.lockById(establishmentId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND,
                        "Estabelecimento não encontrado."));

        if (kitchenRepository.existsByEstablishment_Id(establishmentId)) {
            throw alreadyExists();
        }

        KitchenModel kitchen = new KitchenModel();
        kitchen.setEstablishment(establishment);
        kitchen.setName(normalizeName(name));
        kitchen.setCreatedAt(Instant.now(clock).truncatedTo(ChronoUnit.MICROS));
        kitchen.setCreatedBy(link.getUser());

        try {
            return toResponse(kitchenRepository.saveAndFlush(kitchen));
        } catch (DataIntegrityViolationException e) {
            // Última barreira: o índice único do banco.
            throw alreadyExists();
        }
    }

    @Transactional(readOnly = true)
    public KitchenResponse get(UUID establishmentId, String email) {
        requireRole(email, establishmentId, KITCHEN_READERS);
        return toResponse(requireKitchen(establishmentId));
    }

    /**
     * Vínculo do usuário com o estabelecimento, exigindo um dos papéis. Sem
     * vínculo: 403; papel fora da lista: 403 {@code PERMISSION_DENIED}.
     */
    public UserEstablishment requireRole(String email, UUID establishmentId, Set<UserRoleEnum> roles) {
        UserEstablishment link = accessService.requireMembership(email, establishmentId);
        if (!roles.contains(link.getRole())) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCodes.PERMISSION_DENIED,
                    "Você não tem permissão para esta operação da cozinha.");
        }
        return link;
    }

    public KitchenModel requireKitchen(UUID establishmentId) {
        return kitchenRepository.findByEstablishment_Id(establishmentId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, CODE_KITCHEN_NOT_FOUND,
                        "O estabelecimento ainda não tem uma cozinha."));
    }

    private static String normalizeName(String name) {
        if (name == null || name.isBlank()) {
            return DEFAULT_NAME;
        }
        String trimmed = name.trim();
        if (trimmed.length() > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR,
                    "O nome pode ter no máximo 100 caracteres.");
        }
        return trimmed;
    }

    private static ApiException alreadyExists() {
        return new ApiException(HttpStatus.CONFLICT, CODE_KITCHEN_ALREADY_EXISTS,
                "Este estabelecimento já possui uma cozinha.");
    }

    static KitchenResponse toResponse(KitchenModel kitchen) {
        return new KitchenResponse(
                kitchen.getId(),
                kitchen.getEstablishment().getId(),
                kitchen.getName(),
                kitchen.getCreatedAt()
        );
    }
}
