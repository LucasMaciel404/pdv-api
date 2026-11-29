package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.request.AddItemsRequest;
import com.lucasmaciel404.pdv_api.dto.request.CancelOrderRequest;
import com.lucasmaciel404.pdv_api.dto.response.OrderCancellationResponse;
import com.lucasmaciel404.pdv_api.dto.response.CreateOrderRequest;
import com.lucasmaciel404.pdv_api.dto.response.CreateOrderResponse;
import com.lucasmaciel404.pdv_api.dto.response.GetOrderByCardIdResponse;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.OrderService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * Rotas legadas de pedido. Todas operam dentro do estabelecimento resolvido
 * pelo {@link EstablishmentContextResolver} (header
 * {@value EstablishmentContextResolver#HEADER} ou vínculo único).
 */
@RestController
@RequestMapping("/order")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    @GetMapping("/by-card/{cardCode}")
    public ResponseEntity<GetOrderByCardIdResponse> getOrderByCardCode(
            @PathVariable String cardCode,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false)
            String establishmentId
    ) {
        GetOrderByCardIdResponse response =
                orderService.getOrderByCardId(
                        cardCode,
                        authentication.getName(),
                        establishmentId
                );

        return ResponseEntity.ok(response);
    }

    @PostMapping("/by-card/{cardCode}")
    public ResponseEntity<CreateOrderResponse> createOrder(
            @PathVariable String cardCode,
            @RequestBody CreateOrderRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false)
            String establishmentId
    ) {
        CreateOrderResponse response =
                orderService.createOrderByCardId(
                        cardCode,
                        request.table(),
                        authentication.getName(),
                        establishmentId
                );

        return ResponseEntity.status(201).body(response);
    }

    /**
     * Inclui itens (abre a comanda se preciso) e devolve a visão da comanda no
     * mesmo formato de GET /order/by-card. O preço do item é sempre o do
     * produto no servidor; {@code items[].price} enviado pelo cliente é ignorado.
     */
    @PostMapping("/items")
    public ResponseEntity<GetOrderByCardIdResponse> addItems(
            @RequestBody AddItemsRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false)
            String establishmentId
    ) {
        GetOrderByCardIdResponse response = orderService.addItems(
                request.cardCode(),
                request.tableId(),
                request.items(),
                authentication.getName(),
                establishmentId
        );

        return ResponseEntity.ok(response);
    }

    /**
     * Só fecha com saldo zero (pagamentos confirmados = total). Veja
     * {@link OrderService#closeByOrderId}.
     */
    @PostMapping("/close/{orderId}")
    public ResponseEntity<Void> closeOrder(
            @PathVariable UUID orderId,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false)
            String establishmentId
    ) {
        orderService.closeByOrderId(orderId, authentication.getName(), establishmentId);
        return ResponseEntity.noContent().build();
    }

    /**
     * Cancela uma comanda aberta (OWNER e WAITER). Corpo opcional
     * {@code { "reason": "..." }}. 200 com o cancelamento; repetir devolve o
     * cancelamento original. Veja {@link OrderService#cancelByOrderId}.
     */
    @PostMapping("/cancel/{orderId}")
    public ResponseEntity<OrderCancellationResponse> cancelOrder(
            @PathVariable UUID orderId,
            @Valid @RequestBody(required = false) CancelOrderRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false)
            String establishmentId
    ) {
        return ResponseEntity.ok(orderService.cancelByOrderId(
                orderId,
                request != null ? request.reason() : null,
                authentication.getName(),
                establishmentId
        ));
    }

    @DeleteMapping("/items/{itemId}")
    public ResponseEntity<Void> deleteItems(
            @PathVariable UUID itemId,
            @RequestParam(value = "reason", required = false) String reason,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false)
            String establishmentId
    ) {
        orderService.deleteItemById(itemId, reason, authentication.getName(), establishmentId);

        return ResponseEntity.noContent().build();
    }
}
