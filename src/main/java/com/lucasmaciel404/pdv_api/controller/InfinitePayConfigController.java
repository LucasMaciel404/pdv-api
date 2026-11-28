package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.request.InfinitePayConfigRequest;
import com.lucasmaciel404.pdv_api.dto.response.InfinitePayConfigResponse;
import com.lucasmaciel404.pdv_api.service.infinitepay.InfinitePayConfigService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@Tag(name = "InfinitePay - configuração", description = "Conta InfinitePay do estabelecimento. Somente OWNER.")
@RestController
@RequestMapping("/establishments/{establishmentId}/infinitepay-config")
@RequiredArgsConstructor
public class InfinitePayConfigController {

    private final InfinitePayConfigService service;

    @Operation(summary = "Consulta a configuração ativa (documento mascarado)",
            description = "OWNER do estabelecimento. 404 INFINITEPAY_NOT_CONFIGURED se não houver; "
                    + "403 para WAITER ou para quem não tem vínculo.")
    @GetMapping
    public ResponseEntity<InfinitePayConfigResponse> get(@PathVariable UUID establishmentId,
                                                         Authentication authentication) {
        return ResponseEntity.ok(service.get(establishmentId, authentication.getName()));
    }

    @Operation(summary = "Cria ou atualiza a configuração",
            description = "OWNER. Documento CPF (11) ou CNPJ (14 dígitos), pontuação aceita. "
                    + "Tentativas Tap já iniciadas mantêm o snapshot da conta usada.")
    @PutMapping
    public ResponseEntity<InfinitePayConfigResponse> upsert(
            @PathVariable UUID establishmentId,
            @Valid @RequestBody InfinitePayConfigRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(service.upsert(establishmentId, request, authentication.getName()));
    }

    @Operation(summary = "Desativa a configuração",
            description = "OWNER. A linha é preservada para os pagamentos históricos; novos inícios de Tap "
                    + "passam a responder 409 INFINITEPAY_NOT_CONFIGURED.")
    @DeleteMapping
    public ResponseEntity<Void> deactivate(@PathVariable UUID establishmentId, Authentication authentication) {
        service.deactivate(establishmentId, authentication.getName());
        return ResponseEntity.noContent().build();
    }
}
