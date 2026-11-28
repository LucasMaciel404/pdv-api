package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.CreateJoinRequestRequest;
import com.lucasmaciel404.pdv_api.dto.UpdateJoinRequestStatusRequest;
import com.lucasmaciel404.pdv_api.dto.response.JoinRequestResponse;
import com.lucasmaciel404.pdv_api.model.EstablishmentJoinRequest;
import com.lucasmaciel404.pdv_api.service.EstablishmentJoinRequestService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/establishment-join-requests")
public class EstablishmentJoinRequestController {

    private final EstablishmentJoinRequestService service;

    public EstablishmentJoinRequestController(
            EstablishmentJoinRequestService service
    ) {
        this.service = service;
    }

    /**
     * Cria a solicitação para o usuário autenticado. O campo userId do corpo
     * continua aceito por compatibilidade, mas é ignorado.
     */
    @PostMapping
    public ResponseEntity<JoinRequestResponse> create(
            @RequestBody CreateJoinRequestRequest request,
            Authentication authentication
    ) {
        EstablishmentJoinRequest created = service.create(
                request.establishmentId(),
                authentication.getName()
        );

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(JoinRequestResponse.from(created));
    }

    /** Solicitações feitas pelo próprio usuário autenticado. */
    @GetMapping("/me")
    public ResponseEntity<List<JoinRequestResponse>> findMine(
            Authentication authentication
    ) {
        return ResponseEntity.ok(toResponse(service.findMine(authentication.getName())));
    }

    @GetMapping("/establishment/{establishmentId}")
    public ResponseEntity<List<JoinRequestResponse>> findByEstablishment(
            @PathVariable UUID establishmentId,
            Authentication authentication
    ) {
        return ResponseEntity.ok(toResponse(
                service.findByEstablishment(establishmentId, authentication.getName())
        ));
    }

    @GetMapping("/establishment/{establishmentId}/pending")
    public ResponseEntity<List<JoinRequestResponse>> findPending(
            @PathVariable UUID establishmentId,
            Authentication authentication
    ) {
        return ResponseEntity.ok(toResponse(
                service.findPendingByEstablishment(establishmentId, authentication.getName())
        ));
    }

    @PatchMapping("/{requestId}/status")
    public ResponseEntity<JoinRequestResponse> updateStatus(
            @PathVariable UUID requestId,
            @RequestBody UpdateJoinRequestStatusRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(JoinRequestResponse.from(
                service.updateStatus(requestId, request.status(), authentication.getName())
        ));
    }

    /** O próprio usuário cancela uma solicitação pendente sua. */
    @DeleteMapping("/{requestId}")
    public ResponseEntity<Void> cancel(
            @PathVariable UUID requestId,
            Authentication authentication
    ) {
        service.cancel(requestId, authentication.getName());
        return ResponseEntity.noContent().build();
    }

    private static List<JoinRequestResponse> toResponse(List<EstablishmentJoinRequest> requests) {
        return requests.stream().map(JoinRequestResponse::from).toList();
    }
}
