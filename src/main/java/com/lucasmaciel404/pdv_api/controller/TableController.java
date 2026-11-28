package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.mapper.TableMapper;
import com.lucasmaciel404.pdv_api.dto.request.CreateTableRequest;
import com.lucasmaciel404.pdv_api.dto.request.UpdateTableRequest;
import com.lucasmaciel404.pdv_api.dto.response.TableResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.TableModel;
import com.lucasmaciel404.pdv_api.service.TableService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/tables")
@RequiredArgsConstructor
public class TableController {

    static final String CODE_TABLE_CARD_LINK_REMOVED = "TABLE_CARD_LINK_REMOVED";

    private final TableService tableService;
    private final TableMapper tableMapper;

    @GetMapping("/{id}")
    public ResponseEntity<TableResponse> findById(
            @PathVariable UUID id,
            Authentication authentication
    ) {
        TableModel table = tableService.findById(
                id,
                authentication.getName()
        );

        return ResponseEntity.ok(toResponse(table));
    }

    @GetMapping("/card/{cardId}")
    public ResponseEntity<TableResponse> findByCardId(
            @PathVariable UUID cardId,
            Authentication authentication
    ) {
        TableModel table = tableService.findByCardId(
                cardId,
                authentication.getName()
        );

        return ResponseEntity.ok(toResponse(table));
    }

    @GetMapping("/establishment/{establishmentId}")
    public ResponseEntity<List<TableResponse>> findByEstablishmentId(
            @PathVariable UUID establishmentId,
            Authentication authentication
    ) {
        List<TableModel> tables = tableService.findByEstablishmentId(
                establishmentId,
                authentication.getName()
        );

        Map<UUID, OrderModel> openOrders = tableService.openOrdersByTable(tables);

        List<TableResponse> response = tables.stream()
                .map(table -> tableMapper.toResponse(table, openOrders.get(table.getId())))
                .toList();

        return ResponseEntity.ok(response);
    }

    @PostMapping
    public ResponseEntity<TableResponse> create(
            @Valid @RequestBody CreateTableRequest request,
            Authentication authentication
    ) {
        TableModel table = tableService.create(
                request.number(),
                request.establishment(),
                authentication.getName()
        );

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(toResponse(table));
    }

    @PutMapping("/{id}")
    public ResponseEntity<TableResponse> update(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateTableRequest request,
            Authentication authentication
    ) {
        TableModel table = tableService.update(
                id,
                request.number(),
                authentication.getName()
        );

        return ResponseEntity.ok(toResponse(table));
    }

    /**
     * Removido na V2: o cartão representa a comanda e é associado ao pedido
     * quando a comanda é aberta (POST /order/items ou POST /order/by-card).
     * Um vínculo fixo entre cartão e mesa não existe mais. A rota responde
     * 410 para que um cliente antigo receba uma mensagem clara.
     */
    @PatchMapping("/{id}/card")
    public ResponseEntity<TableResponse> attachCard(@PathVariable UUID id) {
        throw new ApiException(
                HttpStatus.GONE,
                CODE_TABLE_CARD_LINK_REMOVED,
                "O cartão não é mais vinculado à mesa: ele é associado à comanda ao abrir o pedido."
        );
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            Authentication authentication
    ) {
        tableService.delete(id, authentication.getName());

        return ResponseEntity.noContent().build();
    }

    private TableResponse toResponse(TableModel table) {
        return tableMapper.toResponse(
                table,
                tableService.openOrdersByTable(List.of(table)).get(table.getId())
        );
    }
}
