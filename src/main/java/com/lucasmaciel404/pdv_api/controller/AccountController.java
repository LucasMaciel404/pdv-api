package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.request.ChangePasswordRequest;
import com.lucasmaciel404.pdv_api.dto.request.UpdateProfileRequest;
import com.lucasmaciel404.pdv_api.dto.response.MeResponse;
import com.lucasmaciel404.pdv_api.service.AccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Perfil e senha do próprio usuário. GET /me fica no MeController; estas
 * rotas complementam o mesmo recurso. O usuário é sempre o do token.
 */
@Tag(name = "Conta", description = "Perfil e senha do usuário autenticado.")
@RestController
@RequestMapping("/me")
@RequiredArgsConstructor
public class AccountController {

    private final AccountService accountService;

    @Operation(summary = "Atualiza o perfil",
            description = "Só o nome é editável. email igual ao atual é aceito e ignorado; diferente → 400 "
                    + "EMAIL_CHANGE_NOT_SUPPORTED. Qualquer outro campo → 400 PROFILE_FIELD_NOT_EDITABLE. "
                    + "Resposta: o mesmo formato de GET /me.")
    @PatchMapping
    public ResponseEntity<MeResponse> updateProfile(
            @Valid @RequestBody UpdateProfileRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(accountService.updateProfile(authentication.getName(), request));
    }

    @Operation(summary = "Altera a senha",
            description = "Exige a senha atual. 204 sem corpo. Todos os tokens emitidos antes da troca, inclusive o "
                    + "desta requisição, passam a responder 401 TOKEN_INVALID: entre de novo com a senha nova. "
                    + "400 CURRENT_PASSWORD_INCORRECT, NEW_PASSWORD_SAME_AS_CURRENT, VALIDATION_ERROR; 429 RATE_LIMITED.")
    @PostMapping("/password")
    public ResponseEntity<Void> changePassword(
            @Valid @RequestBody ChangePasswordRequest request,
            Authentication authentication
    ) {
        accountService.changePassword(authentication.getName(), request);
        return ResponseEntity.noContent().build();
    }
}
