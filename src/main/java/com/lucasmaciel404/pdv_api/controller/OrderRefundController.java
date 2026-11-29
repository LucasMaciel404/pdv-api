package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.request.ConfirmRefundRequest;
import com.lucasmaciel404.pdv_api.dto.request.FailRefundRequest;
import com.lucasmaciel404.pdv_api.dto.request.RefundRequest;
import com.lucasmaciel404.pdv_api.dto.request.RejectPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.response.RefundResponse;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.payment.OrderRefundService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Estornos de pagamentos de comandas fechadas. Somente OWNER, no
 * estabelecimento do contexto ({@value EstablishmentContextResolver#HEADER}).
 *
 * <ul>
 *   <li>POST /order/{id}/payments/{paymentId}/refunds — solicita (201; 200 se repetição)</li>
 *   <li>GET  /order/{id}/payments/{paymentId}/refunds — estornos do pagamento</li>
 *   <li>GET  /order/{id}/refunds — estornos da comanda</li>
 *   <li>POST /order/{id}/refunds/{refundId}/confirm — o valor foi devolvido</li>
 *   <li>POST /order/{id}/refunds/{refundId}/fail — o estorno não foi realizado</li>
 *   <li>POST /order/{id}/refunds/{refundId}/cancel — desistência da solicitação</li>
 * </ul>
 */
@Tag(name = "Estornos", description = "Estorno manual de pagamentos de comandas fechadas. Somente OWNER. "
        + "O CardOrder não executa o estorno: ele é feito fora (dinheiro ou app InfinitePay) e confirmado aqui.")
@RestController
@RequestMapping("/order/{orderId}")
@RequiredArgsConstructor
public class OrderRefundController {

    private final OrderRefundService refundService;

    @Operation(summary = "Solicita o estorno de um pagamento",
            description = "OWNER. Pagamento CONFIRMED de comanda CLOSED. amount ausente = todo o valor estornável. "
                    + "Nasce PENDING (não é dinheiro devolvido). 201 novo; 200 repetição do mesmo clientRequestId. "
                    + "409 REFUND_ORDER_NOT_CLOSED, REFUND_PAYMENT_NOT_CONFIRMED, REFUND_PENDING_EXISTS, "
                    + "REFUND_EXCEEDS_AVAILABLE, NOTHING_TO_REFUND, IDEMPOTENCY_KEY_REUSED.")
    @PostMapping("/payments/{paymentId}/refunds")
    public ResponseEntity<RefundResponse> request(
            @PathVariable UUID orderId,
            @PathVariable UUID paymentId,
            @Valid @RequestBody RefundRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        OrderRefundService.Registration registration =
                refundService.request(orderId, paymentId, request, authentication.getName(), establishmentId);
        return ResponseEntity.status(registration.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(registration.refund());
    }

    @Operation(summary = "Estornos de um pagamento", description = "OWNER. Em ordem de solicitação.")
    @GetMapping("/payments/{paymentId}/refunds")
    public ResponseEntity<List<RefundResponse>> listByPayment(
            @PathVariable UUID orderId,
            @PathVariable UUID paymentId,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(refundService.listByPayment(orderId, paymentId, authentication.getName(),
                establishmentId));
    }

    @Operation(summary = "Estornos da comanda", description = "OWNER. Em ordem de solicitação.")
    @GetMapping("/refunds")
    public ResponseEntity<List<RefundResponse>> listByOrder(
            @PathVariable UUID orderId,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(refundService.listByOrder(orderId, authentication.getName(), establishmentId));
    }

    @Operation(summary = "Confirma que o estorno foi realizado",
            description = "OWNER, depois de devolver o dinheiro ou estornar no app InfinitePay. PENDING → CONFIRMED. "
                    + "Repetir em CONFIRMED devolve o estado atual. 409 REFUND_NOT_PENDING.")
    @PostMapping("/refunds/{refundId}/confirm")
    public ResponseEntity<RefundResponse> confirm(
            @PathVariable UUID orderId,
            @PathVariable UUID refundId,
            @Valid @RequestBody(required = false) ConfirmRefundRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(refundService.confirm(orderId, refundId,
                request != null ? request.providerReference() : null, authentication.getName(), establishmentId));
    }

    @Operation(summary = "Registra que o estorno não foi realizado",
            description = "OWNER. PENDING → FAILED, com motivo obrigatório. Libera o valor reservado. 409 REFUND_NOT_PENDING.")
    @PostMapping("/refunds/{refundId}/fail")
    public ResponseEntity<RefundResponse> fail(
            @PathVariable UUID orderId,
            @PathVariable UUID refundId,
            @Valid @RequestBody FailRefundRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(refundService.fail(orderId, refundId, request.reason(), authentication.getName(),
                establishmentId));
    }

    @Operation(summary = "Cancela a solicitação de estorno",
            description = "OWNER. PENDING → CANCELED, motivo opcional. Libera o valor reservado. 409 REFUND_NOT_PENDING.")
    @PostMapping("/refunds/{refundId}/cancel")
    public ResponseEntity<RefundResponse> cancel(
            @PathVariable UUID orderId,
            @PathVariable UUID refundId,
            @Valid @RequestBody(required = false) RejectPaymentRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(refundService.cancel(orderId, refundId,
                request != null ? request.reason() : null, authentication.getName(), establishmentId));
    }
}
