package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.response.OrderHistoryPageResponse;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.OrderHistoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * Histórico de pedidos do estabelecimento selecionado. O estabelecimento vem
 * do header {@value EstablishmentContextResolver#HEADER} (ou do vínculo único),
 * como nas demais rotas de pedido: nunca de um parâmetro livre.
 */
@Tag(name = "Histórico de pedidos", description = "Consulta paginada das comandas do estabelecimento. OWNER e WAITER.")
@RestController
@RequestMapping("/order")
@RequiredArgsConstructor
public class OrderHistoryController {

    private final OrderHistoryService historyService;

    @Operation(summary = "Histórico de pedidos",
            description = "OWNER e WAITER do estabelecimento do header X-Establishment-Id (ou do vínculo único). "
                    + "Filtros opcionais: startDate e endDate (yyyy-MM-dd, inclusivos, pela data de criação), "
                    + "status (OPEN, CLOSED, CANCELED; repetido ou separado por vírgula). "
                    + "Paginação: page (a partir de 0) e size (1 a 100, padrão 20). "
                    + "Ordenado do mais recente para o mais antigo. Valores calculados pelo servidor. "
                    + "Erros: 400 INVALID_DATE_RANGE, INVALID_PAGINATION, BAD_REQUEST (formato inválido), "
                    + "ESTABLISHMENT_CONTEXT_REQUIRED, INVALID_ESTABLISHMENT_ID; 403 MEMBERSHIP_REQUIRED, PERMISSION_DENIED.")
    @GetMapping("/history")
    public ResponseEntity<OrderHistoryPageResponse> history(
            @RequestParam(value = "startDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate startDate,
            @RequestParam(value = "endDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate endDate,
            @RequestParam(value = "status", required = false)
            List<OrderStatusEnum> status,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "" + OrderHistoryService.DEFAULT_PAGE_SIZE) int size,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false)
            String establishmentId
    ) {
        return ResponseEntity.ok(historyService.history(
                authentication.getName(),
                establishmentId,
                startDate,
                endDate,
                status,
                page,
                size
        ));
    }
}
