package com.lucasmaciel404.pdv_api.service.payment;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentMethodEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.RefundStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.request.RefundRequest;
import com.lucasmaciel404.pdv_api.dto.response.RefundResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.OrderPaymentModel;
import com.lucasmaciel404.pdv_api.model.OrderPaymentRefundModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRefundRepository;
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
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/**
 * Estornos de pagamentos de comandas fechadas (V13). Somente OWNER.
 *
 * <p><b>Fluxo manual.</b> O CardOrder não executa estornos: não há integração
 * programática com a InfinitePay (o Tap é apenas um deep link, sem chave de
 * API nem rota de estorno documentada) e dinheiro é devolvido em mãos. O
 * estorno nasce {@code PENDING} e só vira {@code CONFIRMED} quando o OWNER
 * confirma que o valor foi devolvido. Pendente nunca conta como devolvido.</p>
 *
 * <ul>
 *   <li>Só pagamentos {@code CONFIRMED} de comandas {@code CLOSED}. A comanda
 *       continua fechada; o pagamento original, o total e o histórico não
 *       mudam.</li>
 *   <li>CONFIRMED + PENDING nunca passam do valor do pagamento. Uma única
 *       solicitação pendente por pagamento.</li>
 *   <li>Toda operação trava a comanda (mesmo lock das rotas de pagamento)
 *       antes de ler e somar os estornos: solicitações e confirmações
 *       simultâneas são serializadas.</li>
 *   <li>Idempotência: {@code clientRequestId} na solicitação; confirmar,
 *       recusar ou cancelar de novo um estorno no mesmo estado devolve o
 *       estado atual.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class OrderRefundService {

    public static final String CODE_REFUND_ORDER_NOT_CLOSED = "REFUND_ORDER_NOT_CLOSED";
    public static final String CODE_REFUND_PAYMENT_NOT_CONFIRMED = "REFUND_PAYMENT_NOT_CONFIRMED";
    public static final String CODE_REFUND_PENDING_EXISTS = "REFUND_PENDING_EXISTS";
    public static final String CODE_REFUND_EXCEEDS_AVAILABLE = "REFUND_EXCEEDS_AVAILABLE";
    public static final String CODE_NOTHING_TO_REFUND = "NOTHING_TO_REFUND";
    public static final String CODE_REFUND_NOT_PENDING = "REFUND_NOT_PENDING";

    public static final String SETTLEMENT_CASH = "MANUAL_CASH";
    public static final String SETTLEMENT_INFINITEPAY = "MANUAL_INFINITEPAY";

    private final OrderRepository orderRepository;
    private final OrderPaymentRepository paymentRepository;
    private final OrderPaymentRefundRepository refundRepository;
    private final EstablishmentContextResolver contextResolver;
    private final Clock clock;

    /** Resultado de uma solicitação: {@code created} false quando foi repetição. */
    public record Registration(RefundResponse refund, boolean created) {
    }

    // ---------------------------------------------------------------------
    // Solicitação
    // ---------------------------------------------------------------------

    @Transactional
    public Registration request(UUID orderId, UUID paymentId, RefundRequest request, String email, String header) {
        UserEstablishment link = requireOwner(email, header);
        OrderModel order = lockOrder(orderId, link);

        if (request.clientRequestId() != null) {
            var existing = refundRepository.findByEstablishment_IdAndClientRequestId(
                    link.getEstablishment().getId(), request.clientRequestId());
            if (existing.isPresent()) {
                OrderPaymentRefundModel refund = existing.get();
                boolean same = refund.getPayment().getId().equals(paymentId)
                        && (request.amount() == null
                        || OrderTotals.money(request.amount()).compareTo(refund.getAmount()) == 0);
                if (!same) {
                    throw new ApiException(HttpStatus.CONFLICT, OrderPaymentService.CODE_IDEMPOTENCY_KEY_REUSED,
                            "Este identificador de requisição já foi usado em outro estorno.");
                }
                return new Registration(toResponse(refund), false);
            }
        }

        OrderPaymentModel payment = paymentRepository.findByIdAndOrder_Id(paymentId, order.getId())
                .orElseThrow(() -> new EntityNotFoundException("Pagamento não encontrado: " + paymentId));

        if (order.getStatus() != OrderStatusEnum.CLOSED) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_REFUND_ORDER_NOT_CLOSED,
                    "Só é possível estornar pagamentos de comandas fechadas.");
        }
        if (payment.getStatus() != PaymentStatusEnum.CONFIRMED) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_REFUND_PAYMENT_NOT_CONFIRMED,
                    "Só pagamentos confirmados podem ser estornados.");
        }
        if (refundRepository.existsByPayment_IdAndStatus(payment.getId(), RefundStatusEnum.PENDING)) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_REFUND_PENDING_EXISTS,
                    "Já existe um estorno pendente deste pagamento. Confirme, registre a falha ou cancele antes.");
        }

        BigDecimal available = sums(payment).available(payment.getAmount());
        if (available.signum() <= 0) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_NOTHING_TO_REFUND,
                    "Este pagamento já foi totalmente estornado.");
        }

        BigDecimal amount = request.amount() != null ? OrderTotals.money(request.amount()) : available;
        if (amount.signum() <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, com.lucasmaciel404.pdv_api.exception.ErrorCodes.VALIDATION_ERROR,
                    "O valor do estorno deve ser maior que zero.");
        }
        if (amount.compareTo(available) > 0) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_REFUND_EXCEEDS_AVAILABLE,
                    "O estorno (" + brl(amount) + ") passa do valor ainda estornável (" + brl(available) + ").");
        }

        OrderPaymentRefundModel refund = new OrderPaymentRefundModel();
        refund.setEstablishment(order.getEstablishment());
        refund.setOrder(order);
        refund.setPayment(payment);
        refund.setPaymentMethod(payment.getMethod());
        refund.setAmount(amount);
        refund.setStatus(RefundStatusEnum.PENDING);
        refund.setReason(request.reason().trim());
        refund.setClientRequestId(request.clientRequestId());
        refund.setRequestedAt(now());
        refund.setRequestedBy(link.getUser());

        return new Registration(toResponse(refundRepository.save(refund)), true);
    }

    // ---------------------------------------------------------------------
    // Encerramento (confirmação, falha, cancelamento)
    // ---------------------------------------------------------------------

    /** O OWNER confirma que o valor foi devolvido. Só então o estorno conta como devolvido. */
    @Transactional
    public RefundResponse confirm(UUID orderId, UUID refundId, String providerReference, String email, String header) {
        UserEstablishment link = requireOwner(email, header);
        OrderModel order = lockOrder(orderId, link);
        OrderPaymentRefundModel refund = findRefund(order, refundId);

        if (refund.getStatus() == RefundStatusEnum.CONFIRMED) {
            return toResponse(refund);
        }
        requirePending(refund);

        // Defesa: com o lock da comanda, o confirmado nunca passa do recebido.
        BigDecimal confirmed = OrderTotals.money(refundRepository.sumByPaymentAndStatus(
                refund.getPayment().getId(), RefundStatusEnum.CONFIRMED));
        if (confirmed.add(refund.getAmount()).compareTo(refund.getPayment().getAmount()) > 0) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_REFUND_EXCEEDS_AVAILABLE,
                    "A confirmação passaria do valor recebido neste pagamento.");
        }

        refund.setStatus(RefundStatusEnum.CONFIRMED);
        refund.setConfirmedAt(now());
        refund.setConfirmedBy(link.getUser());
        refund.setProviderReference(blankToNull(providerReference));
        return toResponse(refundRepository.save(refund));
    }

    /** O estorno não foi realizado (ex.: recusado pelo provedor). Libera o valor reservado. */
    @Transactional
    public RefundResponse fail(UUID orderId, UUID refundId, String reason, String email, String header) {
        return resolve(orderId, refundId, RefundStatusEnum.FAILED, reason, email, header);
    }

    /** O OWNER desiste da solicitação. Libera o valor reservado. */
    @Transactional
    public RefundResponse cancel(UUID orderId, UUID refundId, String reason, String email, String header) {
        return resolve(orderId, refundId, RefundStatusEnum.CANCELED, reason, email, header);
    }

    private RefundResponse resolve(UUID orderId, UUID refundId, RefundStatusEnum target, String reason,
                                   String email, String header) {
        UserEstablishment link = requireOwner(email, header);
        OrderModel order = lockOrder(orderId, link);
        OrderPaymentRefundModel refund = findRefund(order, refundId);

        if (refund.getStatus() == target) {
            return toResponse(refund);
        }
        requirePending(refund);

        String cleanReason = blankToNull(reason);
        if (target == RefundStatusEnum.FAILED && cleanReason == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, com.lucasmaciel404.pdv_api.exception.ErrorCodes.VALIDATION_ERROR,
                    "Informe por que o estorno não foi realizado.");
        }

        refund.setStatus(target);
        refund.setResolvedAt(now());
        refund.setResolvedBy(link.getUser());
        refund.setFailureReason(cleanReason);
        return toResponse(refundRepository.save(refund));
    }

    // ---------------------------------------------------------------------
    // Consulta
    // ---------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<RefundResponse> listByOrder(UUID orderId, String email, String header) {
        UserEstablishment link = requireOwner(email, header);
        OrderModel order = findOrder(orderId, link);
        return refundRepository.findAllByOrder_IdOrderByRequestedAtAsc(order.getId()).stream()
                .map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public List<RefundResponse> listByPayment(UUID orderId, UUID paymentId, String email, String header) {
        UserEstablishment link = requireOwner(email, header);
        OrderModel order = findOrder(orderId, link);
        OrderPaymentModel payment = paymentRepository.findByIdAndOrder_Id(paymentId, order.getId())
                .orElseThrow(() -> new EntityNotFoundException("Pagamento não encontrado: " + paymentId));
        return refundRepository.findAllByPayment_IdOrderByRequestedAtAsc(payment.getId()).stream()
                .map(this::toResponse).toList();
    }

    // ---------------------------------------------------------------------
    // Auxiliares
    // ---------------------------------------------------------------------

    private UserEstablishment requireOwner(String email, String header) {
        UserEstablishment link = contextResolver.resolve(email, header);
        if (link.getRole() != UserRoleEnum.OWNER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Somente o proprietário pode estornar pagamentos");
        }
        return link;
    }

    private OrderModel lockOrder(UUID orderId, UserEstablishment link) {
        return orderRepository.lockByIdAndEstablishmentId(orderId, link.getEstablishment().getId())
                .orElseThrow(() -> new EntityNotFoundException("Comanda não encontrada: " + orderId));
    }

    private OrderModel findOrder(UUID orderId, UserEstablishment link) {
        return orderRepository.findByIdAndEstablishment_Id(orderId, link.getEstablishment().getId())
                .orElseThrow(() -> new EntityNotFoundException("Comanda não encontrada: " + orderId));
    }

    private OrderPaymentRefundModel findRefund(OrderModel order, UUID refundId) {
        return refundRepository.findByIdAndOrder_Id(refundId, order.getId())
                .orElseThrow(() -> new EntityNotFoundException("Estorno não encontrado: " + refundId));
    }

    private static void requirePending(OrderPaymentRefundModel refund) {
        if (refund.getStatus() != RefundStatusEnum.PENDING) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_REFUND_NOT_PENDING,
                    "Este estorno já foi encerrado (" + refund.getStatus() + ").");
        }
    }

    private RefundSums sums(OrderPaymentModel payment) {
        return new RefundSums(
                OrderTotals.money(refundRepository.sumByPaymentAndStatus(payment.getId(), RefundStatusEnum.CONFIRMED)),
                OrderTotals.money(refundRepository.sumByPaymentAndStatus(payment.getId(), RefundStatusEnum.PENDING)));
    }

    /** Precisão do PostgreSQL (microssegundos): resposta e consultas mostram o mesmo instante. */
    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String brl(BigDecimal value) {
        return "R$ " + OrderTotals.money(value).toPlainString().replace('.', ',');
    }

    private RefundResponse toResponse(OrderPaymentRefundModel r) {
        UserModel requestedBy = r.getRequestedBy();
        UserModel confirmedBy = r.getConfirmedBy();
        UserModel resolvedBy = r.getResolvedBy();
        return new RefundResponse(
                r.getId(),
                r.getOrder().getId(),
                r.getPayment().getId(),
                r.getPaymentMethod(),
                OrderTotals.money(r.getAmount()),
                r.getStatus(),
                r.getReason(),
                true,
                r.getPaymentMethod() == PaymentMethodEnum.CASH ? SETTLEMENT_CASH : SETTLEMENT_INFINITEPAY,
                r.getStatus() == RefundStatusEnum.CONFIRMED,
                r.getRequestedAt(),
                requestedBy != null ? requestedBy.getId() : null,
                requestedBy != null ? requestedBy.getName() : null,
                r.getConfirmedAt(),
                confirmedBy != null ? confirmedBy.getId() : null,
                confirmedBy != null ? confirmedBy.getName() : null,
                r.getProviderReference(),
                r.getResolvedAt(),
                resolvedBy != null ? resolvedBy.getName() : null,
                r.getFailureReason()
        );
    }
}
