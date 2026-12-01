package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.enums.model.KitchenTicketStatusEnum;
import com.lucasmaciel404.pdv_api.dto.request.CreateKitchenRequest;
import com.lucasmaciel404.pdv_api.dto.request.UpdateKitchenTicketStatusRequest;
import com.lucasmaciel404.pdv_api.dto.response.KitchenResponse;
import com.lucasmaciel404.pdv_api.dto.response.KitchenTicketPageResponse;
import com.lucasmaciel404.pdv_api.dto.response.KitchenTicketResponse;
import com.lucasmaciel404.pdv_api.service.kitchen.KitchenService;
import com.lucasmaciel404.pdv_api.service.kitchen.KitchenTicketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Cozinha do estabelecimento (KDS). O estabelecimento vem do path; papel e
 * vínculo são conferidos no servidor.
 */
@Tag(name = "Cozinha", description = "Cozinha do estabelecimento, fila de produção e estados de preparo.")
@RestController
@RequestMapping("/establishments/{establishmentId}/kitchen")
@RequiredArgsConstructor
public class KitchenController {

    private final KitchenService kitchenService;
    private final KitchenTicketService ticketService;

    @Operation(summary = "Cria a cozinha do estabelecimento",
            description = "Somente OWNER, com assinatura operacional. Uma cozinha por estabelecimento: "
                    + "409 KITCHEN_ALREADY_EXISTS na segunda. Corpo opcional {name} (padrão \"Cozinha\"). "
                    + "403 PERMISSION_DENIED (não OWNER) ou SUBSCRIPTION_INACTIVE.")
    @PostMapping
    public ResponseEntity<KitchenResponse> create(
            @PathVariable UUID establishmentId,
            @Valid @RequestBody(required = false) CreateKitchenRequest request,
            Authentication authentication
    ) {
        KitchenResponse kitchen = kitchenService.create(
                establishmentId,
                request != null ? request.name() : null,
                authentication.getName()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(kitchen);
    }

    @Operation(summary = "Consulta a cozinha do estabelecimento",
            description = "OWNER, WAITER e KITCHEN. 404 KITCHEN_NOT_FOUND se ainda não foi criada.")
    @GetMapping
    public ResponseEntity<KitchenResponse> get(
            @PathVariable UUID establishmentId,
            Authentication authentication
    ) {
        return ResponseEntity.ok(kitchenService.get(establishmentId, authentication.getName()));
    }

    @Operation(summary = "Fila de produção",
            description = "OWNER e KITCHEN. status (repetível): RECEIVED, IN_PREPARATION, READY, CANCELED; "
                    + "padrão RECEIVED + IN_PREPARATION. Ordenada por ticketNumber (direction ASC = ordem de chegada, "
                    + "DESC = mais recentes). Página 0.., size 1–100 (padrão 50). 404 KITCHEN_NOT_FOUND.")
    @GetMapping("/tickets")
    public ResponseEntity<KitchenTicketPageResponse> queue(
            @PathVariable UUID establishmentId,
            @RequestParam(name = "status", required = false) List<KitchenTicketStatusEnum> statuses,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(defaultValue = "ASC") Sort.Direction direction,
            Authentication authentication
    ) {
        return ResponseEntity.ok(ticketService.queue(
                establishmentId, statuses, page, size, direction, authentication.getName()));
    }

    @Operation(summary = "Detalhes de um ticket",
            description = "OWNER e KITCHEN. 404 KITCHEN_TICKET_NOT_FOUND (inclusive de outro estabelecimento).")
    @GetMapping("/tickets/{ticketId}")
    public ResponseEntity<KitchenTicketResponse> get(
            @PathVariable UUID establishmentId,
            @PathVariable UUID ticketId,
            Authentication authentication
    ) {
        return ResponseEntity.ok(ticketService.get(establishmentId, ticketId, authentication.getName()));
    }

    @Operation(summary = "Atualiza o estado de produção",
            description = "OWNER e KITCHEN. status: IN_PREPARATION ou READY (400 INVALID_TICKET_STATUS para os demais). "
                    + "RECEIVED → IN_PREPARATION | READY; IN_PREPARATION → READY. Mesmo estado: 200 sem alteração. "
                    + "409 INVALID_TICKET_TRANSITION (ex.: READY → IN_PREPARATION) ou KITCHEN_TICKET_CANCELED. "
                    + "READY notifica quem enviou os itens.")
    @PatchMapping("/tickets/{ticketId}/status")
    public ResponseEntity<KitchenTicketResponse> changeStatus(
            @PathVariable UUID establishmentId,
            @PathVariable UUID ticketId,
            @Valid @RequestBody UpdateKitchenTicketStatusRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(ticketService.changeStatus(
                establishmentId, ticketId, request.status(), authentication.getName()));
    }
}
