package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.request.CashPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.request.RejectPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.request.ServiceFeeWaiverRequest;
import com.lucasmaciel404.pdv_api.dto.request.TapPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.request.TapStartRequest;
import com.lucasmaciel404.pdv_api.dto.request.TapDeviceReportRequest;
import com.lucasmaciel404.pdv_api.dto.response.TapStartResponse;
import com.lucasmaciel404.pdv_api.dto.response.OrderPaymentResponse;
import com.lucasmaciel404.pdv_api.dto.response.OrderFinancialSummaryResponse;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.payment.OrderPaymentService;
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
@Tag(name = "Pagamentos da comanda", description = "Dinheiro, InfiniteTap e saldo. Valores sempre calculados pelo servidor.")
@RestController
@RequestMapping("/order/{orderId}")
@RequiredArgsConstructor
public class OrderPaymentController {

    private final OrderPaymentService paymentService;

    @Operation(summary = "Resumo financeiro da comanda",
            description = "WAITER e OWNER. Totais calculados pelo servidor: total, pago (CONFIRMED), reservado (PENDING + DEVICE_REPORTED), saldo e disponível. OWNER recebe todos os pagamentos; WAITER só os de dinheiro, sem nenhum dado do InfiniteTap.")
    @GetMapping("/payments")
    public ResponseEntity<OrderFinancialSummaryResponse> summary(
            @PathVariable UUID orderId,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(paymentService.summary(orderId, authentication.getName(), establishmentId));
    }

    @Operation(summary = "Pagamento em dinheiro",
            description = "WAITER e OWNER. Nasce CONFIRMED; troco calculado pelo servidor. 201 novo, 200 repetição do mesmo clientRequestId. Erros: 409 PAYMENT_EXCEEDS_BALANCE, NOTHING_TO_PAY, ORDER_NOT_OPEN, IDEMPOTENCY_KEY_REUSED; 400 CASH_RECEIVED_INSUFFICIENT.")
    @PostMapping("/payments/cash")
    public ResponseEntity<OrderFinancialSummaryResponse> cash(
            @PathVariable UUID orderId,
            @Valid @RequestBody CashPaymentRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return created(paymentService.registerCash(orderId, request, authentication.getName(), establishmentId));
    }

    @Operation(summary = "InfiniteTap: rota antiga de retorno direto",
            description = "Somente OWNER. Compatibilidade: registra DEVICE_REPORTED sem início prévio (sem conferência de order_id). Mínimo R$ 1,00. Prefira start + device-report.")
    @PostMapping("/payments/infinitepay-tap")
    public ResponseEntity<OrderFinancialSummaryResponse> tap(
            @PathVariable UUID orderId,
            @Valid @RequestBody TapPaymentRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return created(paymentService.reportTap(orderId, request, authentication.getName(), establishmentId));
    }

    @Operation(summary = "InfiniteTap: confirmar (conciliação manual)",
            description = "Somente OWNER. PENDING ou DEVICE_REPORTED para CONFIRMED. Único passo que quita o saldo. 409 PAYMENT_NOT_PENDING.")
    @PostMapping("/payments/{paymentId}/confirm")
    public ResponseEntity<OrderFinancialSummaryResponse> confirm(
            @PathVariable UUID orderId,
            @PathVariable UUID paymentId,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(paymentService.confirm(orderId, paymentId, authentication.getName(), establishmentId));
    }

    @Operation(summary = "InfiniteTap: recusar na conciliação",
            description = "Somente OWNER. Para REJECTED; libera a reserva. Corpo opcional {\"reason\"}.")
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

    /** OWNER: inicia a tentativa (PENDING, reserva o saldo) e devolve os dados do Deep Link. */
    @Operation(summary = "InfiniteTap: iniciar tentativa",
            description = "Somente OWNER. Cria PENDING, reserva o saldo e devolve os dados do Deep Link (amountInCents, paymentMethod, installments, reference = order_id, handle, docNumber). paymentMethod obrigatório; crédito 1 a 12 parcelas de no mínimo R$ 1,00; débito sem parcelas; mínimo R$ 1,00. Erros: 400 TAP_PAYMENT_METHOD_REQUIRED, TAP_INSTALLMENTS_INVALID, TAP_AMOUNT_BELOW_MINIMUM; 409 INFINITEPAY_NOT_CONFIGURED, PAYMENT_EXCEEDS_BALANCE, NOTHING_TO_PAY.")
    @PostMapping("/payments/infinitepay-tap/start")
    public ResponseEntity<TapStartResponse> startTap(
            @PathVariable UUID orderId,
            @Valid @RequestBody(required = false) TapStartRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        TapStartResponse response = paymentService.startTap(orderId,
                request != null ? request : new TapStartRequest(null, null, null, null),
                authentication.getName(), establishmentId);
        return ResponseEntity.status(response.created() ? HttpStatus.CREATED : HttpStatus.OK).body(response);
    }

    /** OWNER: retorno do app InfinitePay (DEVICE_REPORTED). Não confirma o pagamento. */
    @Operation(summary = "InfiniteTap: retorno do dispositivo",
            description = "Somente OWNER. Repassa os parâmetros da result_url. orderId deve ser a reference da tentativa (422 TAP_ORDER_ID_MISMATCH, auditado, reserva mantida). Para DEVICE_REPORTED: nunca confirma, com ou sem warning. Retorno idêntico repetido é idempotente.")
    @PostMapping("/payments/{paymentId}/device-report")
    public ResponseEntity<OrderFinancialSummaryResponse> deviceReport(
            @PathVariable UUID orderId,
            @PathVariable UUID paymentId,
            @Valid @RequestBody(required = false) TapDeviceReportRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(paymentService.reportDevice(orderId, paymentId,
                request != null ? request : new TapDeviceReportRequest(null, null, null),
                authentication.getName(), establishmentId));
    }

    /** OWNER: cancela a tentativa (distinto da recusa). Libera a reserva. */
    @Operation(summary = "InfiniteTap: cancelar tentativa",
            description = "Somente OWNER. Para CANCELED (desistência, distinta da recusa); libera a reserva.")
    @PostMapping("/payments/{paymentId}/cancel")
    public ResponseEntity<OrderFinancialSummaryResponse> cancel(
            @PathVariable UUID orderId,
            @PathVariable UUID paymentId,
            @Valid @RequestBody(required = false) RejectPaymentRequest request,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(paymentService.cancel(orderId, paymentId,
                request != null ? request.reason() : null, authentication.getName(), establishmentId));
    }

    /** OWNER: detalhes de um pagamento (NSU, autorização, conciliação). */
    @Operation(summary = "Detalhe de um pagamento",
            description = "Somente OWNER. Inclui NSU, autorização, metadados do retorno, conta enviada (snapshot, documento mascarado) e handleMatches/documentMatches, que são apenas informativos.")
    @GetMapping("/payments/{paymentId}")
    public ResponseEntity<OrderPaymentResponse> detail(
            @PathVariable UUID orderId,
            @PathVariable UUID paymentId,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(paymentService.detail(orderId, paymentId, authentication.getName(), establishmentId));
    }

    @Operation(summary = "Dispensar ou restaurar a taxa de serviço",
            description = "Somente OWNER. 409 PAYMENTS_EXCEED_TOTAL se o novo total ficar abaixo do pago + reservado. Auditado.")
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
