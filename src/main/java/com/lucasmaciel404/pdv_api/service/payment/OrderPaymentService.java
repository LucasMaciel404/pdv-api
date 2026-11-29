package com.lucasmaciel404.pdv_api.service.payment;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentMethodEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentProviderEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.RefundStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.request.CashPaymentRequest;
import com.lucasmaciel404.pdv_api.dto.enums.model.TapDeviceIncidentKindEnum;
import com.lucasmaciel404.pdv_api.dto.request.TapStartRequest;
import com.lucasmaciel404.pdv_api.dto.request.TapDeviceReportRequest;
import com.lucasmaciel404.pdv_api.dto.enums.model.TapPaymentMethodEnum;
import com.lucasmaciel404.pdv_api.dto.response.OrderFinancialSummaryResponse;
import com.lucasmaciel404.pdv_api.dto.response.OrderPaymentResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.OrderPaymentModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.repository.OrderAuditEventRepository;
import com.lucasmaciel404.pdv_api.repository.OrderItemsRepository;
import com.lucasmaciel404.pdv_api.dto.enums.model.OrderAuditActionEnum;
import com.lucasmaciel404.pdv_api.model.OrderAuditEventModel;
import com.lucasmaciel404.pdv_api.model.OrderItemsModel;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.dto.response.TapDeviceIncidentResponse;
import com.lucasmaciel404.pdv_api.dto.response.TapStartResponse;
import com.lucasmaciel404.pdv_api.model.OrderPaymentDeviceIncidentModel;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentDeviceIncidentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Pagamentos de comanda. O Backend calcula total, saldo e troco; nada do
 * cliente é aceito como valor devido ou como confirmação.
 *
 * <ul>
 *   <li>Dinheiro: WAITER ou OWNER registra; nasce CONFIRMED. Valor recebido
 *       acima da parte paga gera troco.</li>
 *   <li>InfiniteTap: somente OWNER, sempre start → device-report →
 *       conciliação. O início cria PENDING e reserva o valor; o retorno do app
 *       passa a DEVICE_REPORTED e nunca confirma. Só um DEVICE_REPORTED pode
 *       ser confirmado; só um PENDING pode ser cancelado; recusar vale para os
 *       dois. Retorno tardio ou divergente é registrado à parte (V10) sem
 *       alterar o pagamento. Não pode passar do saldo disponível.</li>
 *   <li>Pagamentos parciais e modalidades misturadas são permitidos.</li>
 *   <li>Invariante: pago + pendente ≤ total. A comanda é travada (lock de
 *       escrita) em toda operação que mexe no saldo.</li>
 *   <li>Assinatura RESTRICTED não bloqueia pagamentos nem fechamento.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class OrderPaymentService {

    public static final String CODE_ORDER_NOT_OPEN = "ORDER_NOT_OPEN";
    public static final String CODE_NOTHING_TO_PAY = "NOTHING_TO_PAY";
    public static final String CODE_PAYMENT_EXCEEDS_BALANCE = "PAYMENT_EXCEEDS_BALANCE";
    public static final String CODE_CASH_RECEIVED_INSUFFICIENT = "CASH_RECEIVED_INSUFFICIENT";
    public static final String CODE_PAYMENT_NOT_PENDING = "PAYMENT_NOT_PENDING";
    public static final String CODE_BALANCE_DUE = "BALANCE_DUE";
    public static final String CODE_ORDER_HAS_CONFIRMED_PAYMENTS = "ORDER_HAS_CONFIRMED_PAYMENTS";
    public static final String CODE_ORDER_HAS_PENDING_PAYMENTS = "ORDER_HAS_PENDING_PAYMENTS";
    public static final String CODE_PAYMENTS_EXCEED_TOTAL = "PAYMENTS_EXCEED_TOTAL";
    public static final String CODE_IDEMPOTENCY_KEY_REUSED = "IDEMPOTENCY_KEY_REUSED";
    public static final String CODE_TAP_AMOUNT_BELOW_MINIMUM = "TAP_AMOUNT_BELOW_MINIMUM";
    public static final String CODE_TAP_PAYMENT_METHOD_REQUIRED = "TAP_PAYMENT_METHOD_REQUIRED";
    public static final String CODE_TAP_INSTALLMENTS_INVALID = "TAP_INSTALLMENTS_INVALID";
    public static final String CODE_TAP_ORDER_ID_MISMATCH = "TAP_ORDER_ID_MISMATCH";
    public static final String CODE_TAP_CANCEL_NOT_ALLOWED = "TAP_CANCEL_NOT_ALLOWED";
    public static final String CODE_TAP_DEVICE_REPORT_REQUIRED = "TAP_DEVICE_REPORT_REQUIRED";
    public static final String CODE_TAP_DEVICE_REPORT_LATE = "TAP_DEVICE_REPORT_LATE";
    public static final String CODE_TAP_DEVICE_REPORT_DIVERGENT = "TAP_DEVICE_REPORT_DIVERGENT";

    /** Mínimo do InfiniteTap (documentação: amount >= 100 centavos) e de cada parcela. */
    static final BigDecimal TAP_MINIMUM = new BigDecimal("1.00");
    static final int TAP_MAX_INSTALLMENTS = 12;

    /**
     * Retorno do dispositivo não aplicado ao pagamento (order_id ausente ou
     * divergente, retorno tardio ou divergente). O que foi registrado
     * (auditoria, incidente) é mantido: sem rollback.
     */
    public static class TapReportRejectedException extends ApiException {
        public TapReportRejectedException(String message) {
            this(HttpStatus.UNPROCESSABLE_ENTITY, CODE_TAP_ORDER_ID_MISMATCH, message);
        }

        public TapReportRejectedException(HttpStatus status, String code, String message) {
            super(status, code, message);
        }
    }

    private final OrderRepository orderRepository;
    private final OrderItemsRepository orderItemsRepository;
    private final OrderPaymentRepository paymentRepository;
    private final EstablishmentContextResolver contextResolver;
    private final OrderAuditEventRepository auditRepository;
    private final OrderPaymentDeviceIncidentRepository incidentRepository;
    private final com.lucasmaciel404.pdv_api.service.infinitepay.InfinitePayConfigService infinitePayConfigService;
    private final com.lucasmaciel404.pdv_api.service.crypto.DocumentCipher documentCipher;
    private final Clock clock;
    private final com.lucasmaciel404.pdv_api.repository.OrderPaymentRefundRepository refundRepository;

    /** Resultado de um registro: {@code created=false} quando foi repetição. */
    public record Registration(OrderFinancialSummaryResponse summary, boolean created) {
    }

    /** Valores e saldo de uma comanda, já calculados. */
    public record Balance(OrderTotals totals, BigDecimal paid, BigDecimal pending) {
        public BigDecimal balanceDue() {
            return OrderTotals.money(totals.total().subtract(paid));
        }

        public BigDecimal availableToPay() {
            return OrderTotals.money(totals.total().subtract(paid).subtract(pending));
        }
    }

    // ---------------------------------------------------------------------
    // Consultas
    // ---------------------------------------------------------------------

    @Transactional(readOnly = true)
    public OrderFinancialSummaryResponse summary(UUID orderId, String email, String establishmentHeader) {
        UserEstablishment link = requireOrderRole(email, establishmentHeader);
        OrderModel order = orderRepository.findByIdAndEstablishment_Id(orderId, link.getEstablishment().getId())
                .orElseThrow(() -> orderNotFound(orderId));
        return toSummary(order, isOwner(link));
    }

    // ---------------------------------------------------------------------
    // Registro
    // ---------------------------------------------------------------------

    @Transactional
    public Registration registerCash(UUID orderId, CashPaymentRequest request, String email, String header) {
        UserEstablishment link = requireOrderRole(email, header);
        OrderModel order = lockOpenOrder(orderId, link);

        Registration replay = replay(order, link, request.clientRequestId(), PaymentMethodEnum.CASH);
        if (replay != null) {
            return replay;
        }

        BigDecimal available = balance(order).availableToPay();
        BigDecimal amount = request.amount() != null ? OrderTotals.money(request.amount()) : available;
        requirePayable(amount, available);

        BigDecimal received = OrderTotals.money(request.receivedAmount());
        if (received.compareTo(amount) < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CODE_CASH_RECEIVED_INSUFFICIENT,
                    "O valor recebido (" + brl(received) + ") é menor que o valor a pagar (" + brl(amount) + ").");
        }

        Instant now = Instant.now(clock);
        OrderPaymentModel payment = newPayment(order, link, PaymentMethodEnum.CASH, PaymentProviderEnum.MANUAL,
                amount, request.clientRequestId(), now);
        payment.setStatus(PaymentStatusEnum.CONFIRMED);
        payment.setReceivedAmount(received);
        payment.setChangeAmount(OrderTotals.money(received.subtract(amount)));
        payment.setConfirmedBy(link.getUser());
        payment.setConfirmedAt(now);
        paymentRepository.save(payment);

        return new Registration(toSummary(order, isOwner(link)), true);
    }

    // ---------------------------------------------------------------------
    // Conciliação (somente OWNER)
    // ---------------------------------------------------------------------

    /**
     * Início explícito da tentativa InfiniteTap (OWNER): cria o pagamento
     * PENDING e reserva o valor sob o lock da comanda. A resposta traz os
     * dados para o Mobile montar o Deep Link; abrir o app não prova nada.
     */
    @Transactional
    public TapStartResponse startTap(UUID orderId, TapStartRequest request, String email, String header) {
        UserEstablishment link = requireOwner(email, header);
        // Modalidade e parcelas antes de qualquer lock, pagamento ou reserva.
        requireTapMethod(request.paymentMethod(), request.installments());
        BigDecimal requestedAmount = request.amount();
        UUID clientRequestId = request.clientRequestId();
        OrderModel order = lockOpenOrder(orderId, link);

        if (clientRequestId != null) {
            var existing = paymentRepository
                    .findByEstablishment_IdAndClientRequestId(link.getEstablishment().getId(), clientRequestId);
            if (existing.isPresent()) {
                OrderPaymentModel p = existing.get();
                if (!p.getOrder().getId().equals(order.getId()) || p.getMethod() != PaymentMethodEnum.INFINITEPAY_TAP) {
                    throw new ApiException(HttpStatus.CONFLICT, CODE_IDEMPOTENCY_KEY_REUSED,
                            "Este identificador de requisição já foi usado em outro pagamento.");
                }
                if (!sameTapStart(p, request)) {
                    throw new ApiException(HttpStatus.CONFLICT, CODE_IDEMPOTENCY_KEY_REUSED,
                            "Este identificador de requisição já foi usado com outro valor, modalidade ou parcelas.");
                }
                return TapStartResponse.of(p, documentCipher.tryDecrypt(p.getSentDocNumber(), order.getEstablishment().getId()),
                        toSummary(order, true), false);
            }
        }

        BigDecimal available = balance(order).availableToPay();
        BigDecimal amount = requestedAmount != null ? OrderTotals.money(requestedAmount) : available;
        requirePayable(amount, available);
        requireTapAmount(amount, request.installments());
        // Conta de recebimento sempre a do estabelecimento da comanda (nunca do cliente).
        var account = infinitePayConfigService.requireActiveForTap(order.getEstablishment().getId());
        String accountDoc = documentCipher.decrypt(account.getDocNumber(), order.getEstablishment().getId());

        OrderPaymentModel payment = newPayment(order, link, PaymentMethodEnum.INFINITEPAY_TAP,
                PaymentProviderEnum.INFINITEPAY, amount, clientRequestId, Instant.now(clock));
        payment.setStatus(PaymentStatusEnum.PENDING);
        payment.setTapPaymentMethod(request.paymentMethod());
        payment.setInstallments(request.installments());
        // Snapshot do que vai para o app; o retorno do dispositivo fica em merchant_*.
        payment.setInfinitePayConfig(account);
        payment.setSentHandle(account.getHandle());
        payment.setSentDocNumber(account.getDocNumber());
        paymentRepository.save(payment);
        audit(order, payment, OrderAuditActionEnum.TAP_STARTED, link.getUser(), null);

        return TapStartResponse.of(payment, accountDoc, toSummary(order, true), true);
    }

    /**
     * Retorno do dispositivo (OWNER): PENDING para DEVICE_REPORTED. Nunca
     * confirma, com ou sem {@code warning}.
     *
     * <ul>
     *   <li>{@code orderId} ausente ou diferente da referência da tentativa:
     *       recusado (422), auditado e sem nenhuma mudança no pagamento ou na
     *       reserva.</li>
     *   <li>Mesmo retorno repetido (mesmo order_id e NSU) em DEVICE_REPORTED
     *       ou CONFIRMED: devolve o estado atual sem registrar de novo.</li>
     *   <li>NSU diferente do registrado (DEVICE_REPORTED ou CONFIRMED):
     *       divergente (409 TAP_DEVICE_REPORT_DIVERGENT).</li>
     *   <li>Depois de CANCELED ou REJECTED: tardio (409 TAP_DEVICE_REPORT_LATE),
     *       aceito mesmo com a comanda já fechada.</li>
     * </ul>
     * Tardio e divergente geram um incidente (V10) e um evento de auditoria
     * próprio, sem alterar o pagamento, a reserva nem o saldo. O mesmo
     * retorno repetido não gera um segundo incidente.
     */
    @Transactional(noRollbackFor = TapReportRejectedException.class)
    public OrderFinancialSummaryResponse reportDevice(UUID orderId, UUID paymentId, TapDeviceReportRequest report,
                                                      String email, String header) {
        UserEstablishment link = requireOwner(email, header);
        // Travada em qualquer estado: um retorno tardio pode chegar com a comanda fechada.
        OrderModel order = orderRepository.lockByIdAndEstablishmentId(orderId, link.getEstablishment().getId())
                .orElseThrow(() -> orderNotFound(orderId));
        OrderPaymentModel payment = requireTap(order, paymentId);

        String reportedOrderId = blankToNull(report.orderId());
        String reference = payment.getId().toString();
        if (reportedOrderId == null || !reportedOrderId.equals(reference)) {
            // Auditoria sem os dados do retorno (nada sensível é gravado ou logado).
            audit(order, payment, OrderAuditActionEnum.TAP_DEVICE_REPORT_REJECTED, link.getUser(),
                    reportedOrderId == null ? "order_id ausente" : "order_id divergente da tentativa");
            throw new TapReportRejectedException(reportedOrderId == null
                    ? "O retorno do InfinitePay não trouxe o order_id da tentativa."
                    : "O order_id do retorno não corresponde a esta tentativa.");
        }

        switch (payment.getStatus()) {
            case DEVICE_REPORTED, CONFIRMED -> {
                if (reference.equals(payment.getReportedOrderId())
                        && Objects.equals(payment.getTransactionNsu(), blankToNull(report.transactionNsu()))) {
                    return toSummary(order, true);
                }
                throw recordIncident(order, payment, report, TapDeviceIncidentKindEnum.DIVERGENT, link);
            }
            case CANCELED, REJECTED -> throw recordIncident(order, payment, report, TapDeviceIncidentKindEnum.LATE, link);
            default -> {
                // PENDING: o caminho normal, com a comanda aberta.
            }
        }
        if (order.getStatus() != OrderStatusEnum.OPEN) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_ORDER_NOT_OPEN, "A comanda não está aberta.");
        }

        payment.setStatus(PaymentStatusEnum.DEVICE_REPORTED);
        applyReport(payment, report, order.getEstablishment().getId());
        payment.setReportedAt(Instant.now(clock));
        paymentRepository.save(payment);
        audit(order, payment, OrderAuditActionEnum.TAP_DEVICE_REPORTED, link.getUser(),
                payment.getDeviceWarning() != null ? "retorno com warning" : null);

        return toSummary(order, true);
    }

    /**
     * Conciliação (OWNER): única forma de um Tap quitar o saldo. Exige o
     * retorno do dispositivo (DEVICE_REPORTED); PENDING não pode ser confirmado.
     */
    @Transactional
    public OrderFinancialSummaryResponse confirm(UUID orderId, UUID paymentId, String email, String header) {
        UserEstablishment link = requireOwner(email, header);
        OrderModel order = lockOpenOrder(orderId, link);
        OrderPaymentModel payment = requirePending(order, paymentId);
        if (payment.getStatus() != PaymentStatusEnum.DEVICE_REPORTED) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_TAP_DEVICE_REPORT_REQUIRED,
                    "O pagamento só pode ser confirmado depois do retorno do InfinitePay.");
        }

        payment.setStatus(PaymentStatusEnum.CONFIRMED);
        payment.setConfirmedBy(link.getUser());
        payment.setConfirmedAt(Instant.now(clock));
        paymentRepository.save(payment);
        audit(order, payment, OrderAuditActionEnum.TAP_CONFIRMED, link.getUser(), null);

        return toSummary(order, true);
    }

    /** Recusa na conciliação (OWNER): o valor não entrou. Libera a reserva. */
    @Transactional
    public OrderFinancialSummaryResponse reject(UUID orderId, UUID paymentId, String reason,
                                                String email, String header) {
        UserEstablishment link = requireOwner(email, header);
        OrderModel order = lockOpenOrder(orderId, link);
        OrderPaymentModel payment = requirePending(order, paymentId);

        payment.setStatus(PaymentStatusEnum.REJECTED);
        payment.setRejectedBy(link.getUser());
        payment.setRejectedAt(Instant.now(clock));
        payment.setRejectionReason(blankToNull(reason));
        paymentRepository.save(payment);
        audit(order, payment, OrderAuditActionEnum.TAP_REJECTED, link.getUser(), blankToNull(reason));

        return toSummary(order, true);
    }

    /**
     * Cancelamento da tentativa (OWNER): desistência, distinta da recusa.
     * Somente PENDING; depois do retorno do app (DEVICE_REPORTED) o cliente
     * pode ter sido cobrado, então só cabe confirmar ou recusar. Libera a reserva.
     */
    @Transactional
    public OrderFinancialSummaryResponse cancel(UUID orderId, UUID paymentId, String reason,
                                                String email, String header) {
        UserEstablishment link = requireOwner(email, header);
        OrderModel order = lockOpenOrder(orderId, link);
        OrderPaymentModel payment = requirePending(order, paymentId);
        if (payment.getStatus() != PaymentStatusEnum.PENDING) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_TAP_CANCEL_NOT_ALLOWED,
                    "O InfinitePay já retornou esta tentativa: confira o extrato e confirme ou recuse o pagamento.");
        }

        payment.setStatus(PaymentStatusEnum.CANCELED);
        payment.setCanceledBy(link.getUser());
        payment.setCanceledAt(Instant.now(clock));
        payment.setCancelReason(blankToNull(reason));
        paymentRepository.save(payment);
        audit(order, payment, OrderAuditActionEnum.TAP_CANCELED, link.getUser(), blankToNull(reason));

        return toSummary(order, true);
    }

    /** Detalhes de um pagamento (somente OWNER). */
    @Transactional(readOnly = true)
    public OrderPaymentResponse detail(UUID orderId, UUID paymentId, String email, String header) {
        UserEstablishment link = requireOwner(email, header);
        OrderModel order = orderRepository.findByIdAndEstablishment_Id(orderId, link.getEstablishment().getId())
                .orElseThrow(() -> orderNotFound(orderId));
        OrderPaymentModel payment = paymentRepository.findByIdAndOrder_Id(paymentId, order.getId())
                .orElseThrow(() -> new EntityNotFoundException("Pagamento não encontrado: " + paymentId));
        return toResponse(payment, refundSums(payment.getId()));
    }

    /** Estornos de um pagamento (V13). */
    public RefundSums refundSums(UUID paymentId) {
        return new RefundSums(
                OrderTotals.money(refundRepository.sumByPaymentAndStatus(paymentId, RefundStatusEnum.CONFIRMED)),
                OrderTotals.money(refundRepository.sumByPaymentAndStatus(paymentId, RefundStatusEnum.PENDING)));
    }

    // ---------------------------------------------------------------------
    // Taxa de serviço (somente OWNER)
    // ---------------------------------------------------------------------

    @Transactional
    public OrderFinancialSummaryResponse setServiceFeeWaiver(UUID orderId, boolean waived,
                                                             String email, String header) {
        UserEstablishment link = requireOwner(email, header);
        OrderModel order = lockOpenOrder(orderId, link);

        order.setServiceFeeWaived(waived);
        order.setServiceFeeWaivedBy(waived ? link.getUser() : null);
        order.setServiceFeeWaivedAt(waived ? Instant.now(clock) : null);

        requireTotalCoversPayments(order);
        orderRepository.save(order);
        audit(order, null, waived ? OrderAuditActionEnum.SERVICE_FEE_WAIVED : OrderAuditActionEnum.SERVICE_FEE_RESTORED,
                link.getUser(), null);
        return toSummary(order, true);
    }

    // ---------------------------------------------------------------------
    // Usado pelo fechamento e pela remoção de itens (comanda já travada)
    // ---------------------------------------------------------------------

    public Balance balance(OrderModel order) {
        return new Balance(
                OrderTotals.of(order, orderItemsRepository.findAllByOrder_Id(order.getId())),
                OrderTotals.money(paymentRepository.sumAmount(order.getId(), PaymentStatusEnum.CONFIRMED)),
                OrderTotals.money(paymentRepository.sumAmountIn(order.getId(), PaymentStatusEnum.RESERVING))
        );
    }

    /** Fechamento: exige saldo zero (pagamentos confirmados = total). */
    public OrderTotals requireSettled(OrderModel order) {
        Balance balance = balance(order);
        if (balance.pending().signum() > 0 || balance.balanceDue().signum() != 0) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_BALANCE_DUE,
                    "A comanda ainda tem saldo a pagar (" + brl(balance.balanceDue()) + ")"
                            + (balance.pending().signum() > 0
                            ? ", com " + brl(balance.pending()) + " aguardando conciliação." : "."));
        }
        return balance.totals();
    }

    /**
     * Cancelamento (comanda já travada): recusa com pagamento confirmado
     * (dinheiro ou Tap conciliado; o tratamento é o estorno) ou com tentativa
     * ainda em andamento (PENDING ou DEVICE_REPORTED, que pode virar
     * CONFIRMED). REJECTED e CANCELED são terminais e não impedem.
     */
    public void requireCancelable(OrderModel order) {
        if (paymentRepository.existsByOrder_IdAndStatusIn(order.getId(), List.of(PaymentStatusEnum.CONFIRMED))) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_ORDER_HAS_CONFIRMED_PAYMENTS,
                    "A comanda tem pagamento confirmado e não pode ser cancelada.");
        }
        if (paymentRepository.existsByOrder_IdAndStatusIn(order.getId(), PaymentStatusEnum.RESERVING)) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_ORDER_HAS_PENDING_PAYMENTS,
                    "A comanda tem tentativa de pagamento em andamento. Conclua, recuse ou cancele a tentativa antes.");
        }
    }

    /** Após reduzir o total (remoção de item, dispensa da taxa): pago + pendente ≤ total. */
    public void requireTotalCoversPayments(OrderModel order) {
        Balance balance = balance(order);
        if (balance.availableToPay().signum() < 0) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_PAYMENTS_EXCEED_TOTAL,
                    "A alteração deixaria o total (" + brl(balance.totals().total())
                            + ") abaixo do já pago ou aguardando conciliação ("
                            + brl(balance.paid().add(balance.pending())) + ").");
        }
    }

    public OrderFinancialSummaryResponse toSummary(OrderModel order) {
        return toSummary(order, true);
    }

    /**
     * @param details OWNER: todos os pagamentos. WAITER: somente os de dinheiro (troco
     *                a devolver); nenhum detalhe do InfiniteTap (NSU, autorizacao,
     *                conciliacao). Os totais (pago, reservado, saldo) sao os mesmos.
     */
    public OrderFinancialSummaryResponse toSummary(OrderModel order, boolean details) {
        Balance balance = balance(order);
        boolean open = order.getStatus() == OrderStatusEnum.OPEN;
        List<OrderPaymentModel> rows = paymentRepository.findAllByOrder_IdOrderByCreatedAtAsc(order.getId());
        boolean legacy = isLegacyUntracked(order, rows.isEmpty());
        // Estornos (V13): uma consulta para a comanda, agrupada por pagamento.
        Map<UUID, RefundSums> refunds = RefundSums.byGroup(refundRepository.sumByPaymentForOrder(order.getId()));
        List<OrderPaymentResponse> history = rows.stream()
                .filter(p -> details || p.getMethod() == PaymentMethodEnum.CASH)
                .map(p -> toResponse(p, refunds.getOrDefault(p.getId(), RefundSums.NONE)))
                .toList();
        BigDecimal zero = OrderTotals.money(BigDecimal.ZERO);
        RefundSums orderRefunds = RefundSums.total(refunds.values());
        BigDecimal refunded = OrderTotals.money(orderRefunds.refunded());

        return new OrderFinancialSummaryResponse(
                order.getId(),
                order.getStatus(),
                balance.totals().subtotal(),
                balance.totals().serviceFeePercentage(),
                balance.totals().serviceFeeWaived(),
                balance.totals().serviceFeeAmount(),
                balance.totals().total(),
                balance.paid(),
                balance.pending(),
                // Encerrada pelo fluxo anterior ou cancelada: nada a cobrar.
                legacy || order.getStatus() == OrderStatusEnum.CANCELED ? zero : balance.balanceDue(),
                open ? balance.availableToPay() : zero,
                open && balance.pending().signum() == 0 && balance.balanceDue().signum() == 0,
                legacy,
                history,
                refunded,
                OrderTotals.money(orderRefunds.pending()),
                OrderTotals.money(balance.paid().subtract(refunded)),
                orderRefunds.available(balance.paid())
        );
    }

    /**
     * Comanda encerrada antes da T9: CLOSED, sem nenhum pagamento registrado e
     * sem o percentual congelado. Todo fechamento da T9 congela o percentual
     * (V5), então uma comanda fechada no fluxo novo nunca é tratada como
     * antiga, mesmo com total zero. Os dados históricos não são alterados.
     * Público para o histórico de pedidos aplicar a mesma regra.
     */
    public static boolean isLegacyUntracked(OrderModel order, boolean noPayments) {
        return order.getStatus() == OrderStatusEnum.CLOSED
                && !order.isServiceFeePercentageFrozen()
                && noPayments;
    }

    // ---------------------------------------------------------------------
    // Auxiliares
    // ---------------------------------------------------------------------

    private UserEstablishment requireOrderRole(String email, String header) {
        UserEstablishment link = contextResolver.resolve(email, header);
        if (link.getRole() != UserRoleEnum.OWNER && link.getRole() != UserRoleEnum.WAITER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Você não tem permissão para operar pedidos");
        }
        return link;
    }

    private UserEstablishment requireOwner(String email, String header) {
        UserEstablishment link = contextResolver.resolve(email, header);
        if (link.getRole() != UserRoleEnum.OWNER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Somente o proprietário pode executar esta operação");
        }
        return link;
    }

    private OrderModel lockOpenOrder(UUID orderId, UserEstablishment link) {
        OrderModel order = orderRepository.lockByIdAndEstablishmentId(orderId, link.getEstablishment().getId())
                .orElseThrow(() -> orderNotFound(orderId));
        if (order.getStatus() != OrderStatusEnum.OPEN) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_ORDER_NOT_OPEN, "A comanda não está aberta.");
        }
        return order;
    }

    /** Repetição do mesmo clientRequestId: devolve o estado atual sem registrar de novo. */
    private Registration replay(OrderModel order, UserEstablishment link, UUID clientRequestId,
                                PaymentMethodEnum method) {
        if (clientRequestId == null) {
            return null;
        }
        return paymentRepository
                .findByEstablishment_IdAndClientRequestId(link.getEstablishment().getId(), clientRequestId)
                .map(existing -> {
                    if (!existing.getOrder().getId().equals(order.getId()) || existing.getMethod() != method) {
                        throw new ApiException(HttpStatus.CONFLICT, CODE_IDEMPOTENCY_KEY_REUSED,
                                "Este identificador de requisição já foi usado em outro pagamento.");
                    }
                    // Repetição devolve a mesma visão da primeira resposta (WAITER sem detalhes do Tap).
                    return new Registration(toSummary(order, isOwner(link)), false);
                })
                .orElse(null);
    }

    private static void requirePayable(BigDecimal amount, BigDecimal available) {
        if (available.signum() <= 0) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_NOTHING_TO_PAY,
                    "Não há saldo disponível para pagamento nesta comanda.");
        }
        if (amount.signum() <= 0 || amount.compareTo(available) > 0) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_PAYMENT_EXCEEDS_BALANCE,
                    "O valor (" + brl(amount) + ") é maior que o saldo disponível (" + brl(available) + ").");
        }
    }

    private OrderPaymentModel requirePending(OrderModel order, UUID paymentId) {
        OrderPaymentModel payment = paymentRepository.findByIdAndOrder_Id(paymentId, order.getId())
                .orElseThrow(() -> new EntityNotFoundException("Pagamento não encontrado: " + paymentId));
        if (!PaymentStatusEnum.RESERVING.contains(payment.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_PAYMENT_NOT_PENDING,
                    "O pagamento não está aguardando conciliação.");
        }
        return payment;
    }

    private OrderPaymentModel requireTap(OrderModel order, UUID paymentId) {
        OrderPaymentModel payment = paymentRepository.findByIdAndOrder_Id(paymentId, order.getId())
                .orElseThrow(() -> new EntityNotFoundException("Pagamento não encontrado: " + paymentId));
        if (payment.getMethod() != PaymentMethodEnum.INFINITEPAY_TAP) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_PAYMENT_NOT_PENDING, "O pagamento não é InfiniteTap.");
        }
        return payment;
    }

    /** Modalidade obrigatória; crédito com 1 a 12 parcelas; débito sem parcelas. */
    private static void requireTapMethod(TapPaymentMethodEnum method, Integer installments) {
        if (method == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CODE_TAP_PAYMENT_METHOD_REQUIRED,
                    "Informe a modalidade do InfiniteTap: CREDIT ou DEBIT.");
        }
        if (method == TapPaymentMethodEnum.DEBIT && installments != null) {
            throw installmentsInvalid("Pagamento no débito não aceita parcelas.");
        }
        if (method == TapPaymentMethodEnum.CREDIT
                && (installments == null || installments < 1 || installments > TAP_MAX_INSTALLMENTS)) {
            throw installmentsInvalid("No crédito, informe de 1 a " + TAP_MAX_INSTALLMENTS + " parcelas.");
        }
    }

    /** Valor mínimo de R$ 1,00 e, no crédito, de R$ 1,00 por parcela. */
    private static void requireTapAmount(BigDecimal amount, Integer installments) {
        if (amount.compareTo(TAP_MINIMUM) < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CODE_TAP_AMOUNT_BELOW_MINIMUM,
                    "O valor mínimo do InfiniteTap é " + brl(TAP_MINIMUM) + ".");
        }
        if (installments != null && amount.compareTo(TAP_MINIMUM.multiply(BigDecimal.valueOf(installments))) < 0) {
            throw installmentsInvalid("Cada parcela precisa ser de pelo menos " + brl(TAP_MINIMUM) + ".");
        }
    }

    private static ApiException installmentsInvalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, CODE_TAP_INSTALLMENTS_INVALID, message);
    }

    /** Guarda os dados do retorno (diagnóstico e suporte); nenhum deles confirma o pagamento. */
    private void applyReport(OrderPaymentModel payment, TapDeviceReportRequest report, UUID establishmentId) {
        payment.setReportedOrderId(blankToNull(report.orderId()));
        payment.setTransactionNsu(blankToNull(report.transactionNsu()));
        payment.setAuthorizationCode(blankToNull(report.authorizationCode()));
        payment.setCardBrand(blankToNull(report.cardBrand()));
        payment.setDeviceUserId(blankToNull(report.userId()));
        payment.setDeviceAccessId(blankToNull(report.accessId()));
        payment.setMerchantHandle(blankToNull(report.handle()));
        // Criptografado antes de gravar; sem chave configurada, 503 e nada é salvo.
        payment.setMerchantDocument(documentCipher.encrypt(blankToNull(report.merchantDocument()), establishmentId));
        payment.setDeviceWarning(blankToNull(report.warning()));
    }

    /** Conta enviada x conta devolvida pelo app: null quando falta um dos lados. Só informativo. */
    private static Boolean handleMatches(OrderPaymentModel p) {
        return p.getSentHandle() == null || p.getMerchantHandle() == null ? null
                : p.getSentHandle().equalsIgnoreCase(p.getMerchantHandle());
    }

    private static Boolean documentMatches(String sentDoc, String returnedDoc) {
        String returned = com.lucasmaciel404.pdv_api.service.infinitepay.DocumentMask.digits(returnedDoc);
        return sentDoc == null || returned == null || returned.isEmpty() ? null : sentDoc.equals(returned);
    }

    private static boolean isOwner(UserEstablishment link) {
        return link.getRole() == UserRoleEnum.OWNER;
    }

    private OrderAuditEventModel audit(OrderModel order, OrderPaymentModel payment, OrderAuditActionEnum action,
                                       UserModel actor, String reason) {
        OrderAuditEventModel event = new OrderAuditEventModel();
        event.setEstablishment(order.getEstablishment());
        event.setOrder(order);
        event.setPayment(payment);
        event.setAction(action);
        event.setActor(actor);
        event.setOccurredAt(Instant.now(clock));
        event.setAmount(payment != null ? payment.getAmount() : null);
        event.setReason(reason);
        return auditRepository.save(event);
    }

    /** Auditoria da remoção de item: snapshot do item antes de apagá-lo. */
    public void auditItemRemoval(OrderModel order, OrderItemsModel item, UserModel actor, String reason) {
        OrderAuditEventModel event = new OrderAuditEventModel();
        event.setEstablishment(order.getEstablishment());
        event.setOrder(order);
        event.setAction(OrderAuditActionEnum.ITEM_REMOVED);
        event.setActor(actor);
        event.setOccurredAt(Instant.now(clock));
        event.setOrderItemId(item.getId());
        event.setProductId(item.getProduct() != null ? item.getProduct().getId() : null);
        event.setProductName(item.getProduct() != null ? item.getProduct().getName() : "(produto removido)");
        event.setQuantity(item.getQuantity());
        event.setUnitPrice(OrderTotals.money(item.getUnitPrice()));
        event.setLineTotal(OrderTotals.money(item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity()))));
        event.setReason(blankToNull(reason));
        auditRepository.save(event);
    }

    private static OrderPaymentModel newPayment(OrderModel order, UserEstablishment link, PaymentMethodEnum method,
                                                PaymentProviderEnum provider, BigDecimal amount,
                                                UUID clientRequestId, Instant now) {
        OrderPaymentModel payment = new OrderPaymentModel();
        payment.setOrder(order);
        payment.setEstablishment(order.getEstablishment());
        payment.setMethod(method);
        payment.setProvider(provider);
        payment.setAmount(amount);
        payment.setClientRequestId(clientRequestId);
        payment.setCreatedBy(link.getUser());
        payment.setCreatedAt(now);

        // A taxa fica congelada a partir do primeiro pagamento, para que uma
        // mudança no padrão do estabelecimento não altere o total já cobrado.
        if (!order.isServiceFeePercentageFrozen()) {
            order.setServiceFeePercentage(OrderTotals.effectivePercentage(order));
            order.setServiceFeePercentageFrozen(true);
        }
        return payment;
    }

    private OrderPaymentResponse toResponse(OrderPaymentModel p, RefundSums refunds) {
        boolean confirmed = p.getStatus() == PaymentStatusEnum.CONFIRMED;
        UUID establishmentId = p.getEstablishment().getId();
        String sentDoc = documentCipher.tryDecrypt(p.getSentDocNumber(), establishmentId);
        String returnedDoc = documentCipher.tryDecrypt(p.getMerchantDocument(), establishmentId);
        return new OrderPaymentResponse(
                p.getId(), p.getMethod(), p.getProvider(), p.getStatus(), p.getAmount(),
                p.getReceivedAmount(), p.getChangeAmount(), p.getTransactionNsu(), p.getAuthorizationCode(),
                p.getCreatedBy() != null ? p.getCreatedBy().getName() : null,
                p.getCreatedAt(), p.getConfirmedAt(), p.getRejectedAt(), p.getRejectionReason(),
                p.getTapPaymentMethod(), p.getInstallments(), p.getReportedOrderId(), p.getCardBrand(),
                p.getDeviceUserId(), p.getDeviceAccessId(), p.getMerchantHandle(), maskDocument(returnedDoc),
                p.getDeviceWarning(),
                p.getSentHandle(),
                maskDocument(sentDoc),
                handleMatches(p),
                documentMatches(sentDoc, returnedDoc),
                p.getMethod() == PaymentMethodEnum.INFINITEPAY_TAP
                        ? incidentRepository.findAllByPayment_IdOrderByReportedAtAsc(p.getId()).stream()
                                .map(i -> toIncidentResponse(i, establishmentId)).toList()
                        : List.of(),
                OrderTotals.money(refunds.refunded()),
                OrderTotals.money(refunds.pending()),
                confirmed ? refunds.available(p.getAmount()) : OrderTotals.money(BigDecimal.ZERO)
        );
    }

    private TapDeviceIncidentResponse toIncidentResponse(OrderPaymentDeviceIncidentModel i, UUID establishmentId) {
        return new TapDeviceIncidentResponse(
                i.getId(), i.getKind(), i.getPaymentStatus(), i.getReportedAt(),
                i.getReportedBy() != null ? i.getReportedBy().getName() : null,
                i.getReportedOrderId(), i.getTransactionNsu(), i.getAuthorizationCode(), i.getCardBrand(),
                i.getDeviceUserId(), i.getDeviceAccessId(), i.getMerchantHandle(),
                maskDocument(documentCipher.tryDecrypt(i.getMerchantDocument(), establishmentId)),
                i.getDeviceWarning()
        );
    }

    /** Nenhuma resposta devolve o documento completo: só os 4 últimos dígitos. */
    private static String maskDocument(String document) {
        return com.lucasmaciel404.pdv_api.service.infinitepay.DocumentMask.mask(
                com.lucasmaciel404.pdv_api.service.infinitepay.DocumentMask.digits(document));
    }

    /**
     * Repetição do início: mesma modalidade e parcelas, e mesmo valor. Sem
     * {@code amount} (todo o saldo) vale o valor já reservado na tentativa original.
     */
    private static boolean sameTapStart(OrderPaymentModel p, TapStartRequest request) {
        return p.getTapPaymentMethod() == request.paymentMethod()
                && Objects.equals(p.getInstallments(), request.installments())
                && (request.amount() == null || OrderTotals.money(request.amount()).compareTo(p.getAmount()) == 0);
    }

    /**
     * Retorno tardio ou divergente: grava o incidente (documento criptografado)
     * e um evento de auditoria próprio, sem tocar no pagamento. O mesmo
     * retorno repetido (mesma impressão digital) não gera novo registro.
     * Devolve a exceção a lançar; a transação não é desfeita.
     */
    private TapReportRejectedException recordIncident(OrderModel order, OrderPaymentModel payment,
                                                      TapDeviceReportRequest report, TapDeviceIncidentKindEnum kind,
                                                      UserEstablishment link) {
        UUID establishmentId = order.getEstablishment().getId();
        String fingerprint = fingerprint(report);
        if (!incidentRepository.existsByPayment_IdAndFingerprint(payment.getId(), fingerprint)) {
            OrderAuditEventModel event = audit(order, payment,
                    kind == TapDeviceIncidentKindEnum.LATE
                            ? OrderAuditActionEnum.TAP_DEVICE_REPORT_LATE
                            : OrderAuditActionEnum.TAP_DEVICE_REPORT_DIVERGENT,
                    link.getUser(),
                    (kind == TapDeviceIncidentKindEnum.LATE ? "retorno após " : "NSU divergente com o pagamento ")
                            + payment.getStatus());

            OrderPaymentDeviceIncidentModel incident = new OrderPaymentDeviceIncidentModel();
            incident.setEstablishment(order.getEstablishment());
            incident.setOrder(order);
            incident.setPayment(payment);
            incident.setAuditEvent(event);
            incident.setKind(kind);
            incident.setPaymentStatus(payment.getStatus());
            incident.setReportedOrderId(blankToNull(report.orderId()));
            incident.setTransactionNsu(blankToNull(report.transactionNsu()));
            incident.setAuthorizationCode(blankToNull(report.authorizationCode()));
            incident.setCardBrand(blankToNull(report.cardBrand()));
            incident.setDeviceUserId(blankToNull(report.userId()));
            incident.setDeviceAccessId(blankToNull(report.accessId()));
            incident.setMerchantHandle(blankToNull(report.handle()));
            incident.setMerchantDocument(documentCipher.encrypt(blankToNull(report.merchantDocument()), establishmentId));
            incident.setDeviceWarning(blankToNull(report.warning()));
            incident.setFingerprint(fingerprint);
            incident.setReportedBy(link.getUser());
            incident.setReportedAt(Instant.now(clock));
            incidentRepository.save(incident);
        }

        return kind == TapDeviceIncidentKindEnum.LATE
                ? new TapReportRejectedException(HttpStatus.CONFLICT, CODE_TAP_DEVICE_REPORT_LATE,
                        "Retorno do InfinitePay recebido depois de a tentativa ser encerrada (" + payment.getStatus()
                                + "). Foi registrado para conferência; nada foi alterado.")
                : new TapReportRejectedException(HttpStatus.CONFLICT, CODE_TAP_DEVICE_REPORT_DIVERGENT,
                        "Retorno do InfinitePay com NSU diferente do já registrado. Foi registrado para conferência; "
                                + "nada foi alterado.");
    }

    /** SHA-256 do retorno normalizado (campos em ordem fixa; documento só com dígitos). */
    static String fingerprint(TapDeviceReportRequest report) {
        String canonical = String.join("\u001f",
                Objects.toString(blankToNull(report.orderId()), ""),
                Objects.toString(blankToNull(report.transactionNsu()), ""),
                Objects.toString(blankToNull(report.authorizationCode()), ""),
                Objects.toString(blankToNull(report.cardBrand()), ""),
                Objects.toString(blankToNull(report.userId()), ""),
                Objects.toString(blankToNull(report.accessId()), ""),
                Objects.toString(blankToNull(report.handle()), ""),
                Objects.toString(com.lucasmaciel404.pdv_api.service.infinitepay.DocumentMask
                        .digits(blankToNull(report.merchantDocument())), ""),
                Objects.toString(blankToNull(report.warning()), ""));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponível", e);
        }
    }

    private static EntityNotFoundException orderNotFound(UUID orderId) {
        return new EntityNotFoundException("Order not found: " + orderId);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    static String brl(BigDecimal value) {
        return "R$ " + OrderTotals.money(value).toPlainString().replace('.', ',');
    }
}
