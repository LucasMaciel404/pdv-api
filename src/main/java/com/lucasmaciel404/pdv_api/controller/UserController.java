package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.response.UserSummaryResponse;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.EstablishmentUserLookupService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/users")
@RequiredArgsConstructor
public class UserController {

    private final EstablishmentUserLookupService lookupService;

    /**
     * Somente o OWNER do estabelecimento selecionado. Devolve apenas usuários
     * com solicitação ou vínculo nesse estabelecimento; os demais ids são
     * omitidos.
     */
    @PostMapping("/by-ids")
    public ResponseEntity<List<UserSummaryResponse>> findByIds(
            @RequestBody List<UUID> ids,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false)
            String establishmentId
    ) {
        return ResponseEntity.ok(lookupService.findRelatedUsers(
                ids,
                authentication.getName(),
                establishmentId
        ));
    }
}