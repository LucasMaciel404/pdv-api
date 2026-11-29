package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.request.ServiceFeeConfigRequest;
import com.lucasmaciel404.pdv_api.dto.response.ServiceFeeConfigResponse;
import com.lucasmaciel404.pdv_api.service.EstablishmentServiceFeeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Taxa de serviço do estabelecimento. O estabelecimento vem do path e o
 * vínculo de quem chama é conferido no servidor.
 */
@Tag(name = "Taxa de serviço", description = "Percentual aplicado às comandas abertas a partir da configuração.")
@RestController
@RequestMapping("/establishments/{establishmentId}/service-fee")
@RequiredArgsConstructor
public class EstablishmentServiceFeeController {

    private final EstablishmentServiceFeeService serviceFeeService;

    @Operation(summary = "Consulta a taxa de serviço",
            description = "OWNER e WAITER do estabelecimento. 403 PERMISSION_DENIED para os demais.")
    @GetMapping
    public ResponseEntity<ServiceFeeConfigResponse> get(
            @PathVariable UUID establishmentId,
            Authentication authentication
    ) {
        return ResponseEntity.ok(serviceFeeService.get(establishmentId, authentication.getName()));
    }

    @Operation(summary = "Altera a taxa de serviço",
            description = "Somente OWNER, com assinatura operacional. serviceFeePercentage de 0 a 100, até 2 casas "
                    + "(0 desativa). Vale para as comandas abertas depois da alteração; as já abertas, fechadas, "
                    + "pagamentos e histórico não mudam. 400 VALIDATION_ERROR, BAD_REQUEST; 403 PERMISSION_DENIED, "
                    + "SUBSCRIPTION_INACTIVE.")
    @PutMapping
    public ResponseEntity<ServiceFeeConfigResponse> update(
            @PathVariable UUID establishmentId,
            @Valid @RequestBody ServiceFeeConfigRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(serviceFeeService.update(
                establishmentId,
                request.serviceFeePercentage(),
                authentication.getName()
        ));
    }
}
