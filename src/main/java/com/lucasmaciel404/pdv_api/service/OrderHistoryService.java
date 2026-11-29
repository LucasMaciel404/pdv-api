package com.lucasmaciel404.pdv_api.service;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.response.OrderHistoryItemResponse;
import com.lucasmaciel404.pdv_api.dto.response.OrderHistoryPageResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.OrderItemsModel;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.repository.OrderItemsRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRepository.OrderPaymentTotals;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.payment.OrderPaymentService;
import com.lucasmaciel404.pdv_api.service.payment.OrderTotals;
import com.lucasmaciel404.pdv_api.service.payment.RefundSums;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRefundRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Histórico de pedidos do estabelecimento selecionado (GET /order/history).
 *
 * <ul>
 *   <li>Acesso: OWNER e WAITER do estabelecimento resolvido pelo
 *       {@link EstablishmentContextResolver} (header
 *       {@value EstablishmentContextResolver#HEADER} ou vínculo único). Um
 *       estabelecimento sem vínculo responde 403 {@code MEMBERSHIP_REQUIRED}.</li>
 *   <li>Período: datas de criação do pedido, inclusivas, no relógio do
 *       servidor ({@code createdAt} é gravado sem fuso).</li>
 *   <li>Paginação e ordenação ({@code createdAt} desc, desempate por id) no
 *       banco. Itens e pagamentos da página são lidos em uma consulta cada.</li>
 *   <li>Valores: {@link OrderTotals} e as somas de pagamento, as mesmas regras
 *       do resumo financeiro da comanda. Nada é gravado.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class OrderHistoryService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;

    public static final String CODE_INVALID_DATE_RANGE = "INVALID_DATE_RANGE";
    public static final String CODE_INVALID_PAGINATION = "INVALID_PAGINATION";

    /** Datas aceitas em startDate e endDate (fora disso, 400 INVALID_DATE_RANGE). */
    public static final LocalDate MIN_DATE = LocalDate.of(1970, 1, 1);
    public static final LocalDate MAX_DATE = LocalDate.of(9999, 12, 30);

    /** Limites usados quando o período não é informado (sem parâmetros nulos na consulta). */
    static final LocalDateTime UNBOUNDED_FROM = MIN_DATE.atStartOfDay();
    static final LocalDateTime UNBOUNDED_TO = MAX_DATE.plusDays(1).atStartOfDay();

    private static final Sort NEWEST_FIRST =
            Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final OrderRepository orderRepository;
    private final OrderItemsRepository orderItemsRepository;
    private final OrderPaymentRepository paymentRepository;
    private final EstablishmentContextResolver contextResolver;
    private final OrderPaymentRefundRepository refundRepository;

    /**
     * @param startDate primeiro dia (inclusivo) de criação; null = sem limite
     * @param endDate   último dia (inclusivo) de criação; null = sem limite
     * @param statuses  status aceitos; vazio ou null = todos
     * @param page      página, a partir de 0
     * @param size      itens por página, de 1 a {@value #MAX_PAGE_SIZE}
     */
    @Transactional(readOnly = true)
    public OrderHistoryPageResponse history(
            String email,
            String establishmentHeader,
            LocalDate startDate,
            LocalDate endDate,
            Collection<OrderStatusEnum> statuses,
            int page,
            int size
    ) {
        UUID establishmentId = requireOrderAccess(email, establishmentHeader);

        validatePagination(page, size);
        validatePeriod(startDate, endDate);

        Set<OrderStatusEnum> statusFilter = statuses == null || statuses.isEmpty()
                ? EnumSet.allOf(OrderStatusEnum.class)
                : EnumSet.copyOf(statuses);

        LocalDateTime from = startDate != null ? startDate.atStartOfDay() : UNBOUNDED_FROM;
        LocalDateTime to = endDate != null ? endDate.plusDays(1).atStartOfDay() : UNBOUNDED_TO;

        Page<OrderModel> orders = orderRepository.findHistory(
                establishmentId,
                statusFilter,
                from,
                to,
                PageRequest.of(page, size, NEWEST_FIRST)
        );

        List<OrderHistoryItemResponse> content = toItems(orders.getContent());

        return new OrderHistoryPageResponse(
                content,
                page,
                size,
                orders.getTotalElements(),
                orders.getTotalPages(),
                orders.hasNext()
        );
    }

    private UUID requireOrderAccess(String email, String establishmentHeader) {
        UserEstablishment link = contextResolver.resolve(email, establishmentHeader);

        if (link.getRole() != UserRoleEnum.OWNER && link.getRole() != UserRoleEnum.WAITER) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Você não tem permissão para consultar pedidos"
            );
        }

        return link.getEstablishment().getId();
    }

    private static void validatePagination(int page, int size) {
        if (page < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CODE_INVALID_PAGINATION,
                    "O parâmetro page deve ser maior ou igual a 0.");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CODE_INVALID_PAGINATION,
                    "O parâmetro size deve estar entre 1 e " + MAX_PAGE_SIZE + ".");
        }
    }

    private static void validatePeriod(LocalDate startDate, LocalDate endDate) {
        if (startDate != null && endDate != null && startDate.isAfter(endDate)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CODE_INVALID_DATE_RANGE,
                    "A data inicial (startDate) não pode ser posterior à data final (endDate).");
        }
        if (outOfRange(startDate) || outOfRange(endDate)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CODE_INVALID_DATE_RANGE,
                    "As datas devem estar entre " + MIN_DATE + " e " + MAX_DATE + ".");
        }
    }

    private static boolean outOfRange(LocalDate date) {
        return date != null && (date.isBefore(MIN_DATE) || date.isAfter(MAX_DATE));
    }

    /** Monta a página com uma consulta de itens e uma de pagamentos (sem N+1). */
    private List<OrderHistoryItemResponse> toItems(List<OrderModel> orders) {
        if (orders.isEmpty()) {
            return List.of();
        }

        // Itens só das comandas cujo valor não está gravado (abertas e canceladas).
        Set<UUID> needItems = new HashSet<>();
        List<UUID> orderIds = new ArrayList<>(orders.size());
        for (OrderModel order : orders) {
            orderIds.add(order.getId());
            if (!hasFrozenTotals(order)) {
                needItems.add(order.getId());
            }
        }

        Map<UUID, List<OrderItemsModel>> itemsByOrder = new HashMap<>();
        if (!needItems.isEmpty()) {
            for (OrderItemsModel item : orderItemsRepository.findAllByOrder_IdIn(needItems)) {
                itemsByOrder.computeIfAbsent(item.getOrder().getId(), id -> new ArrayList<>()).add(item);
            }
        }

        Map<UUID, PaymentSums> paymentsByOrder = new HashMap<>();
        for (OrderPaymentTotals row : paymentRepository.sumByOrderAndStatus(orderIds)) {
            paymentsByOrder.computeIfAbsent(row.getOrderId(), id -> new PaymentSums()).add(row);
        }

        // Estornos (V13) da página numa consulta.
        Map<UUID, RefundSums> refundsByOrder = RefundSums.byGroup(refundRepository.sumByOrders(orderIds));

        return orders.stream()
                .map(order -> toItem(
                        order,
                        itemsByOrder.getOrDefault(order.getId(), List.of()),
                        paymentsByOrder.getOrDefault(order.getId(), new PaymentSums()),
                        refundsByOrder.getOrDefault(order.getId(), RefundSums.NONE)
                ))
                .toList();
    }

    /** Mesma condição de {@link OrderTotals#of}: valores gravados na comanda. */
    private static boolean hasFrozenTotals(OrderModel order) {
        return OrderTotals.hasRecordedTotals(order);
    }

    private static OrderHistoryItemResponse toItem(
            OrderModel order,
            List<OrderItemsModel> items,
            PaymentSums payments,
            RefundSums refunds
    ) {
        OrderTotals totals = OrderTotals.of(order, items);
        BigDecimal paid = OrderTotals.money(payments.confirmed);
        BigDecimal pending = OrderTotals.money(payments.reserving);
        boolean legacy = OrderPaymentService.isLegacyUntracked(order, payments.count == 0);

        return new OrderHistoryItemResponse(
                order.getId(),
                order.getStatus(),
                order.getTable().getNumber(),
                order.getCard() != null ? order.getCard().getCardCode() : null,
                order.getCreatedAt(),
                order.getClosedAt(),
                totals.subtotal(),
                totals.serviceFeePercentage(),
                totals.serviceFeeWaived(),
                totals.serviceFeeAmount(),
                totals.total(),
                paid,
                pending,
                // Anterior à T9 ou cancelada: nada a cobrar.
                legacy || order.getStatus() == OrderStatusEnum.CANCELED
                        ? OrderTotals.money(BigDecimal.ZERO)
                        : OrderTotals.money(totals.total().subtract(paid)),
                legacy,
                order.getCanceledAt(),
                order.getCanceledBy() != null ? order.getCanceledBy().getName() : null,
                order.getCancelReason(),
                OrderTotals.money(refunds.refunded()),
                OrderTotals.money(refunds.pending()),
                OrderTotals.money(paid.subtract(refunds.refunded()))
        );
    }

    /** Somas de pagamento de uma comanda, por grupo de status. */
    private static final class PaymentSums {
        private BigDecimal confirmed = BigDecimal.ZERO;
        private BigDecimal reserving = BigDecimal.ZERO;
        private long count;

        void add(OrderPaymentTotals row) {
            BigDecimal amount = row.getAmount() == null ? BigDecimal.ZERO : row.getAmount();

            if (row.getStatus() == PaymentStatusEnum.CONFIRMED) {
                confirmed = confirmed.add(amount);
            } else if (PaymentStatusEnum.RESERVING.contains(row.getStatus())) {
                reserving = reserving.add(amount);
            }

            count += row.getPayments();
        }
    }
}
