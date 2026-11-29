
package com.lucasmaciel404.pdv_api.service;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.response.DashboardResponse;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.OrderItemsModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.OrderItemsRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRefundRepository;
import com.lucasmaciel404.pdv_api.service.payment.RefundSums;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.service.payment.OrderTotals;
import jakarta.transaction.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class DashboardService {

    private final OrderRepository orderRepository;
    private final OrderItemsRepository orderItemsRepository;
    private final UserRepository userRepository;
    private final UserEstablishmentRepository userEstablishmentRepository;
    private final OrderPaymentRefundRepository refundRepository;

    public DashboardService(
            OrderRepository orderRepository,
            OrderItemsRepository orderItemsRepository,
            UserRepository userRepository,
            UserEstablishmentRepository userEstablishmentRepository,
            OrderPaymentRefundRepository refundRepository
    ) {
        this.orderRepository = orderRepository;
        this.orderItemsRepository = orderItemsRepository;
        this.userRepository = userRepository;
        this.userEstablishmentRepository = userEstablishmentRepository;
        this.refundRepository = refundRepository;
    }

    @Transactional
    public DashboardResponse getDashboard(
            UUID establishmentId,
            String period,
            String email
    ) {
        validateOwner(email, establishmentId);

        LocalDate today = LocalDate.now();
        LocalDate startDate;

        switch (period) {
            case "today" -> startDate = today;
            case "7d" -> startDate = today.minusDays(6);
            case "30d" -> startDate = today.minusDays(29);
            default -> throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Período inválido. Utilize today, 7d ou 30d"
            );
        }

        LocalDateTime start = startDate.atStartOfDay();
        LocalDateTime end = today.plusDays(1).atStartOfDay();

        // Vendas finalizadas: comandas CLOSED pela data de fechamento. A receita
        // é o total congelado no fechamento (subtotal + taxa efetivamente
        // cobrada, já com a dispensa), nunca recalculado a partir dos produtos
        // nem somado aos pagamentos. Comanda aberta (inclusive com pagamento
        // PENDING ou DEVICE_REPORTED) não entra.
        List<OrderModel> orders =
                orderRepository
                        .findByEstablishment_IdAndStatusAndClosedAtGreaterThanEqualAndClosedAtLessThan(
                                establishmentId,
                                OrderStatusEnum.CLOSED,
                                start,
                                end
                        );

        Map<UUID, List<OrderItemsModel>> itemsByOrder = new HashMap<>();
        if (!orders.isEmpty()) {
            orderItemsRepository
                    .findAllByOrder_IdIn(orders.stream().map(OrderModel::getId).toList())
                    .forEach(item -> itemsByOrder
                            .computeIfAbsent(item.getOrder().getId(), id -> new ArrayList<>())
                            .add(item));
        }

        // Estornos dessas comandas (V13), numa consulta. Só CONFIRMED reduz o
        // líquido; PENDING é informativo; FAILED e CANCELED não contam.
        Map<UUID, RefundSums> refundsByOrder = orders.isEmpty()
                ? Map.of()
                : RefundSums.byGroup(refundRepository.sumForClosedOrders(establishmentId, start, end));

        BigDecimal totalRevenue = BigDecimal.ZERO;
        BigDecimal totalRefunded = BigDecimal.ZERO;
        BigDecimal totalPendingRefund = BigDecimal.ZERO;
        Map<LocalDate, BigDecimal> revenueByDay = new HashMap<>();
        Map<LocalDate, BigDecimal> refundedByDay = new HashMap<>();
        Map<UUID, ProductAccumulator> products = new HashMap<>();

        for (OrderModel order : orders) {
            List<OrderItemsModel> items = itemsByOrder.getOrDefault(order.getId(), List.of());

            BigDecimal orderTotal = OrderTotals.of(order, items).total();
            LocalDate day = order.getClosedAt().toLocalDate();
            totalRevenue = totalRevenue.add(orderTotal);
            revenueByDay.merge(day, orderTotal, BigDecimal::add);

            RefundSums refunds = refundsByOrder.getOrDefault(order.getId(), RefundSums.NONE);
            totalRefunded = totalRefunded.add(refunds.refunded());
            totalPendingRefund = totalPendingRefund.add(refunds.pending());
            refundedByDay.merge(day, refunds.refunded(), BigDecimal::add);

            // Ranking de produtos: valor dos itens pelo preço congelado (sem a taxa).
            for (OrderItemsModel item : items) {
                BigDecimal itemRevenue = OrderTotals.money(item.getUnitPrice()
                        .multiply(BigDecimal.valueOf(item.getQuantity())));

                UUID productId = item.getProduct().getId();

                ProductAccumulator accumulator = products.computeIfAbsent(
                        productId,
                        id -> new ProductAccumulator(
                                id,
                                item.getProduct().getName()
                        )
                );

                accumulator.quantity += item.getQuantity();
                accumulator.revenue =
                        accumulator.revenue.add(itemRevenue);
            }
        }

        List<DashboardResponse.SaleByDay> salesByDay =
                new ArrayList<>();

        for (LocalDate date = startDate;
             !date.isAfter(today);
             date = date.plusDays(1)) {

            BigDecimal dayRevenue = revenueByDay.getOrDefault(date, BigDecimal.ZERO);
            BigDecimal dayRefunded = refundedByDay.getOrDefault(date, BigDecimal.ZERO);
            salesByDay.add(
                    new DashboardResponse.SaleByDay(
                            date.toString(),
                            dayRevenue,
                            OrderTotals.money(dayRevenue.subtract(dayRefunded))
                    )
            );
        }

        List<DashboardResponse.TopProduct> topProducts =
                products.values()
                        .stream()
                        .sorted(
                                Comparator.comparingLong(
                                        (ProductAccumulator p) -> p.quantity
                                ).reversed()
                        )
                        .limit(5)
                        .map(p -> new DashboardResponse.TopProduct(
                                p.id.toString(),
                                p.name,
                                p.quantity,
                                p.revenue
                        ))
                        .toList();

        BigDecimal averageTicket = orders.isEmpty()
                ? BigDecimal.ZERO
                : totalRevenue.divide(
                BigDecimal.valueOf(orders.size()),
                2,
                RoundingMode.HALF_UP
        );

        return new DashboardResponse(
                totalRevenue,
                orders.size(),
                averageTicket,
                salesByDay,
                topProducts,
                OrderTotals.money(totalRefunded),
                OrderTotals.money(totalPendingRefund),
                OrderTotals.money(totalRevenue.subtract(totalRefunded))
        );
    }

    private void validateOwner(
            String email,
            UUID establishmentId
    ) {
        UserModel user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Usuário autenticado não encontrado"
                ));

        if (!Boolean.TRUE.equals(user.getActive())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Usuário inativo"
            );
        }

        UserEstablishment membership =
                userEstablishmentRepository
                        .findByUser_IdAndEstablishment_Id(
                                user.getId(),
                                establishmentId
                        )
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.FORBIDDEN,
                                "Você não possui acesso a este estabelecimento"
                        ));

        if (membership.getRole() != UserRoleEnum.OWNER) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Somente o proprietário pode visualizar o dashboard"
            );
        }

        if (!Boolean.TRUE.equals(
                membership.getEstablishment().getActive()
        )) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Estabelecimento inativo"
            );
        }
    }

    private static class ProductAccumulator {
        private final UUID id;
        private final String name;
        private long quantity;
        private BigDecimal revenue = BigDecimal.ZERO;

        private ProductAccumulator(UUID id, String name) {
            this.id = id;
            this.name = name;
        }
    }
}
