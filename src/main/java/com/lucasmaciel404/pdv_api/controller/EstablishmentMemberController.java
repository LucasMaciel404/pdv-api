package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.request.UpdateMemberRoleRequest;
import com.lucasmaciel404.pdv_api.dto.response.EstablishmentMemberResponse;
import com.lucasmaciel404.pdv_api.service.EstablishmentMemberService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Gestão de funcionários do estabelecimento (somente OWNER). O estabelecimento
 * vem do path e o vínculo de OWNER do usuário autenticado é conferido no
 * servidor, como nas demais rotas administrativas do estabelecimento.
 */
@Tag(name = "Funcionários", description = "Membros do estabelecimento: listar, alterar papel e remover vínculo. Somente OWNER.")
@RestController
@RequestMapping("/establishments/{establishmentId}/members")
@RequiredArgsConstructor
public class EstablishmentMemberController {

    private final EstablishmentMemberService memberService;

    @Operation(summary = "Lista os membros do estabelecimento",
            description = "Somente OWNER. OWNERs primeiro, depois WAITERs, por nome. Sem senha, token ou dados da Stripe. "
                    + "403 PERMISSION_DENIED para WAITER, sem vínculo ou estabelecimento inexistente.")
    @GetMapping
    public ResponseEntity<List<EstablishmentMemberResponse>> list(
            @PathVariable UUID establishmentId,
            Authentication authentication
    ) {
        return ResponseEntity.ok(memberService.list(establishmentId, authentication.getName()));
    }

    @Operation(summary = "Altera o papel de um membro",
            description = "Somente OWNER. role: OWNER, WAITER ou KITCHEN (mesmo papel = 200 sem alteração). "
                    + "400 INVALID_ROLE (USER), VALIDATION_ERROR (role ausente), BAD_REQUEST (valor desconhecido); "
                    + "403 PERMISSION_DENIED; 404 MEMBER_NOT_FOUND; 409 LAST_OWNER (rebaixaria o último OWNER ativo).")
    @PatchMapping("/{userId}/role")
    public ResponseEntity<EstablishmentMemberResponse> changeRole(
            @PathVariable UUID establishmentId,
            @PathVariable UUID userId,
            @Valid @RequestBody UpdateMemberRoleRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(memberService.changeRole(
                establishmentId,
                userId,
                request.role(),
                authentication.getName()
        ));
    }

    @Operation(summary = "Remove o vínculo de um membro",
            description = "Somente OWNER. Apaga só o vínculo e as solicitações de entrada do usuário neste "
                    + "estabelecimento; a conta do usuário continua existindo. 204. "
                    + "403 PERMISSION_DENIED; 404 MEMBER_NOT_FOUND; 409 LAST_OWNER (removeria o último OWNER ativo).")
    @DeleteMapping("/{userId}")
    public ResponseEntity<Void> remove(
            @PathVariable UUID establishmentId,
            @PathVariable UUID userId,
            Authentication authentication
    ) {
        memberService.remove(establishmentId, userId, authentication.getName());
        return ResponseEntity.noContent().build();
    }
}
