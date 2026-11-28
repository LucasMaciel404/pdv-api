package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.request.CashPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.request.RejectPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.request.ServiceFeeWaiverRequest;
import com.lucasmaciel404.pdv_api.dto.request.TapPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.response.OrderFinancialSummaryResponse;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.payment.OrderPaymentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Financeiro da comanda. Todas as respostas trazem a situação recalculada
 * pelo servidor (total, pago, pendente, saldo).
 *
 * <ul>
 *   <li>GET  /order/{id}/payments — WAITER/OWNER</li>
 *   <li>POST /order/{id}/payments/cash — WAITER/OWNER (201; 200 se repetição)</li>
 *   <li>POST /order/{id}/payments/infinitepay-tap — OWNER (201; 200 se repetição)</li>
 *   <li>POST /order/{id}/payments/{paymentId}/confirm — OWNER</li>
 *   <li>POST /order/{id}/payments/{paymentId}/reject — OWNER</li>
 *   <li>PUT  /order/{id}/service-fee-waiver — OWNER</li>
 * </ul>
 */
@RestController
@RequestMapping("/order/{orderId}")
@RequiredArgsConstructor
public class OrderPaymentController {

    private final OrderPaymentService paymentService;

    @GetMapping("/payments")
    public ResponseEntity<OrderFinancialSummaryResponse> summary(
            @PathVariable UUID orderId,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(paymentService.summary(orderId, authentication.getName(), establishmentId));
    }

    @PostMapping("/payments/cash")
    public ResponseEntity<OrderFinancialSummaryResponse> cash(
            @PathVariable UUID orderId,
            @Valid @RequestBody CashPaymentRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return created(paymentService.registerCash(orderId, request, authentication.getName(), establishmentId));
    }

    @PostMapping("/payments/infinitepay-tap")
    public ResponseEntity<OrderFinancialSummaryResponse> tap(
            @PathVariable UUID orderId,
            @Valid @RequestBody TapPaymentRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return created(paymentService.reportTap(orderId, request, authentication.getName(), establishmentId));
    }

    @PostMapping("/payments/{paymentId}/confirm")
    public ResponseEntity<OrderFinancialSummaryResponse> confirm(
            @PathVariable UUID orderId,
            @PathVariable UUID paymentId,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(paymentService.confirm(orderId, paymentId, authentication.getName(), establishmentId));
    }

    @PostMapping("/payments/{paymentId}/reject")
    public ResponseEntity<OrderFinancialSummaryResponse> reject(
            @PathVariable UUID orderId,
            @PathVariable UUID paymentId,
            @Valid @RequestBody(required = false) RejectPaymentRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(paymentService.reject(orderId, paymentId,
                request != null ? request.reason() : null, authentication.getName(), establishmentId));
    }

    @PutMapping("/service-fee-waiver")
    public ResponseEntity<OrderFinancialSummaryResponse> serviceFeeWaiver(
            @PathVariable UUID orderId,
            @Valid @RequestBody ServiceFeeWaiverRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(paymentService.setServiceFeeWaiver(orderId, request.waived(),
                authentication.getName(), establishmentId));
    }

    private static ResponseEntity<OrderFinancialSummaryResponse> created(OrderPaymentService.Registration result) {
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.summary());
    }
}
