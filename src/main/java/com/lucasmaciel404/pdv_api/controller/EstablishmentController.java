package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.request.AddUserToEstablishmentRequest;
import com.lucasmaciel404.pdv_api.dto.request.CreateEstablishmentRequest;
import com.lucasmaciel404.pdv_api.dto.request.UpdateEstablishmentRequest;
import jakarta.validation.Valid;
import com.lucasmaciel404.pdv_api.dto.response.AddUserToEstablishmentResponse;
import com.lucasmaciel404.pdv_api.dto.response.CreateEstablishmentResponse;
import com.lucasmaciel404.pdv_api.dto.response.FindAllEstablishmentsResponse;
import com.lucasmaciel404.pdv_api.dto.response.FindEstablishmentByIdResponse;
import com.lucasmaciel404.pdv_api.dto.response.FindEstablishmentsByUserResponse;
import com.lucasmaciel404.pdv_api.dto.response.UpdateEstablishmentResponse;
import com.lucasmaciel404.pdv_api.dto.mapper.EstablishmentMapper;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.EstablishmentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/establishments")
public class EstablishmentController {

    private final EstablishmentService establishmentService;
    private final EstablishmentMapper establishmentMapper;
    private final UserEstablishmentRepository userEstablishmentRepository;

    /**
     * Cria o estabelecimento e o vínculo OWNER. 201; sem assinatura pendente
     * operacional, 403 SUBSCRIPTION_REQUIRED.
     */
    @PostMapping
    public ResponseEntity<CreateEstablishmentResponse> create(
            @Valid @RequestBody CreateEstablishmentRequest request,
            Authentication authentication
    ) {
        Establishment data = new Establishment();
        data.setName(request.name().trim());
        data.setDefaultServiceFeePercentage(request.defaultServiceFeePercentage());

        Establishment created = establishmentService.create(data, authentication.getName());

        return ResponseEntity.status(HttpStatus.CREATED).body(
                establishmentMapper.toCreateResponse(created)
        );
    }

    @PostMapping("/{establishmentId}")
    public ResponseEntity<AddUserToEstablishmentResponse> addUserToEstablishment(
            @PathVariable UUID establishmentId,
            @RequestBody AddUserToEstablishmentRequest request,
            Authentication authentication
    ) {
        UserEstablishment userEstablishment =
                establishmentService.setUserToEstablishment(
                        request.userId(),
                        establishmentId,
                        request.role(),
                        authentication.getName()
                );

        AddUserToEstablishmentResponse response =
                establishmentMapper.toAddUserResponse(userEstablishment);

        return ResponseEntity.ok(response);
    }

    /**
     * Busca usada para pedir entrada como funcionário: somente
     * estabelecimentos ativos, com id, nome, active e createdAt.
     */
    @GetMapping
    public ResponseEntity<FindAllEstablishmentsResponse> findAll() {
        List<Establishment> establishments = establishmentService.findAllActive();

        return ResponseEntity.ok(
                establishmentMapper.toFindAllResponse(establishments)
        );
    }

    /** Somente quem tem vínculo (OWNER ou WAITER). Inexistente: 404. */
    @GetMapping("/{id}")
    public ResponseEntity<FindEstablishmentByIdResponse> findById(
            @PathVariable UUID id,
            Authentication authentication
    ) {
        Establishment establishment = establishmentService.findForMember(id, authentication.getName());

        return ResponseEntity.ok(
                establishmentMapper.toFindByIdResponse(establishment)
        );
    }

    @GetMapping("/user/{userId}")
    public ResponseEntity<FindEstablishmentsByUserResponse> findByUser(
            @PathVariable UUID userId,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false)
            String establishmentId
    ) {
        UserEstablishment userEstablishment =
                establishmentService.getEstablishWithUserId(
                        userId,
                        authentication.getName(),
                        establishmentId
                );

        return ResponseEntity.ok(
                establishmentMapper.toFindByUserResponse(userEstablishment)
        );
    }

    /** OWNER. {@code active} ausente mantém o valor atual. */
    @PutMapping("/{id}")
    public ResponseEntity<UpdateEstablishmentResponse> update(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateEstablishmentRequest request,
            Authentication authentication
    ) {
        Establishment data = new Establishment();
        data.setName(request.name().trim());
        data.setActive(request.active());

        Establishment updated = establishmentService.update(
                id,
                data,
                authentication.getName()
        );

        return ResponseEntity.ok(
                establishmentMapper.toUpdateResponse(updated)
        );
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            Authentication authentication
    ) {
        establishmentService.delete(id, authentication.getName());

        return ResponseEntity.noContent().build();
    }
    /** Só o próprio usuário ou o OWNER do estabelecimento (403 para os demais). */
    @GetMapping("/establishment/{establishmentId}/user/{userId}/waiter")
    public ResponseEntity<Boolean> hasWaiterRole(
            @PathVariable UUID establishmentId,
            @PathVariable UUID userId,
            Authentication authentication
    ) {
        establishmentService.requireSelfOrOwner(userId, establishmentId, authentication.getName());

        boolean accepted = userEstablishmentRepository
                .existsByUser_IdAndEstablishment_IdAndRole(
                        userId,
                        establishmentId,
                        UserRoleEnum.WAITER
                );

        return ResponseEntity.ok(accepted);
    }
}
