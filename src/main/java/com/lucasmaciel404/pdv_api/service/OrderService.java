package com.lucasmaciel404.pdv_api.service;

import com.lucasmaciel404.pdv_api.dto.PedidoDTO;
import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.mapper.OrderItemMapper;
import com.lucasmaciel404.pdv_api.dto.mapper.OrderMapper;
import com.lucasmaciel404.pdv_api.dto.response.CreateOrderResponse;
import com.lucasmaciel404.pdv_api.dto.response.GetOrderByCardIdResponse;
import com.lucasmaciel404.pdv_api.dto.response.OrderCancellationResponse;
import com.lucasmaciel404.pdv_api.exception.ErrorCodes;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.dto.response.OrderItemResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.CardModel;
import com.lucasmaciel404.pdv_api.model.OrderItemsModel;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.ProductModel;
import com.lucasmaciel404.pdv_api.model.TableModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.repository.CardRepository;
import com.lucasmaciel404.pdv_api.repository.OrderItemsRepository;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.repository.ProductRepository;
import com.lucasmaciel404.pdv_api.repository.TableRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.payment.OrderPaymentService;
import com.lucasmaciel404.pdv_api.service.payment.OrderTotals;
import com.lucasmaciel404.pdv_api.service.kitchen.KitchenTicketService;
import java.util.ArrayList;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import java.math.BigDecimal;
import java.util.List;
import java.math.RoundingMode;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orderRepository;
    private final TableRepository tableRepository;
    private final CardRepository cardRepository;
    private final OrderItemsRepository orderItemsRepository;
    private final ProductRepository productRepository;
    private final EstablishmentContextResolver contextResolver;
    private final AccessService accessService;
    private final OrderPaymentService paymentService;
    private final KitchenTicketService kitchenTickets;

    public static final String CODE_CARD_INACTIVE = "CARD_INACTIVE";
    public static final String CODE_TABLE_INACTIVE = "TABLE_INACTIVE";
    public static final String CODE_PRODUCT_INACTIVE = "PRODUCT_INACTIVE";
    public static final String CODE_CARD_IN_USE = "CARD_IN_USE";
    public static final String CODE_TABLE_OCCUPIED = "TABLE_OCCUPIED";
    public static final String CODE_ORDER_CLOSED = "ORDER_CLOSED";

    // Mensagens legadas mantidas para o Mobile, que exibe o campo message.
    static final String MESSAGE_CARD_IN_USE = "Card is already linked to another table.";
    static final String MESSAGE_TABLE_OCCUPIED = "Table is already linked to another card.";

    // ---------------------------------------------------------------------
    // Acesso e recursos escopados ao estabelecimento selecionado
    // ---------------------------------------------------------------------

    /**
     * Resolve o estabelecimento da requisição e exige um vínculo OWNER ou
     * WAITER com ele. Todas as consultas seguintes usam o id devolvido.
     */
    private UUID requireOrderAccess(String email, String establishmentHeader) {
        UserEstablishment link = contextResolver.resolve(email, establishmentHeader);

        if (link.getRole() != UserRoleEnum.OWNER
                && link.getRole() != UserRoleEnum.WAITER) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Você não tem permissão para operar pedidos"
            );
        }

        return link.getEstablishment().getId();
    }

    /**
     * Cartão ativo do estabelecimento, com lock de escrita. Em toda abertura,
     * a mesa é travada antes do cartão (ordem fixa, sem risco de deadlock).
     */
    private CardModel lockActiveCard(
            String cardCode,
            UUID establishmentId,
            String notFoundMessage
    ) {
        CardModel card = cardRepository
                .lockByCardCodeAndEstablishmentId(cardCode, establishmentId)
                .orElseThrow(() -> new EntityNotFoundException(notFoundMessage));

        if (!Boolean.TRUE.equals(card.getActive())) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    CODE_CARD_INACTIVE,
                    "Cartão inativo"
            );
        }

        return card;
    }

    /** Mesa ativa do estabelecimento, com lock de escrita. */
    private TableModel lockActiveTable(
            UUID tableId,
            UUID establishmentId,
            String notFoundMessage
    ) {
        TableModel table = tableRepository
                .lockByIdAndEstablishmentId(tableId, establishmentId)
                .orElseThrow(() -> new EntityNotFoundException(notFoundMessage));

        if (!Boolean.TRUE.equals(table.getActive())) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    CODE_TABLE_INACTIVE,
                    "Mesa inativa"
            );
        }

        return table;
    }

    private ProductModel requireActiveProduct(UUID productId, UUID establishmentId) {
        ProductModel product = productRepository
                .findByIdAndEstablishmentId(productId, establishmentId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Product not found with id " + productId
                ));

        if (!Boolean.TRUE.equals(product.getActive())) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    CODE_PRODUCT_INACTIVE,
                    "Produto inativo: " + productId
            );
        }

        return product;
    }

    /**
     * Comanda aberta para o par cartão + mesa, com a mesa e o cartão já
     * travados pela transação atual.
     *
     * <ul>
     *   <li>Cartão com comanda aberta nesta mesa: devolve essa comanda.</li>
     *   <li>Cartão com comanda aberta em outra mesa: 409 CARD_IN_USE.</li>
     *   <li>Cartão livre e mesa com outra comanda aberta: 409 TABLE_OCCUPIED.</li>
     *   <li>Cartão e mesa livres: abre uma nova comanda, se permitido.</li>
     * </ul>
     *
     * Os índices ux_orders_open_card e ux_orders_open_table garantem as
     * mesmas regras no banco.
     */
    private OrderModel resolveOpenOrder(
            CardModel card,
            TableModel table,
            boolean reuseExisting
    ) {
        Optional<OrderModel> cardOrder =
                orderRepository.findFirstByCard_IdAndStatus(card.getId(), OrderStatusEnum.OPEN);

        if (cardOrder.isPresent()) {
            if (reuseExisting && cardOrder.get().getTable().getId().equals(table.getId())) {
                return cardOrder.get();
            }

            throw new ApiException(HttpStatus.CONFLICT, CODE_CARD_IN_USE, MESSAGE_CARD_IN_USE);
        }

        if (orderRepository.findByTable_IdAndStatus(table.getId(), OrderStatusEnum.OPEN) != null) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_TABLE_OCCUPIED, MESSAGE_TABLE_OCCUPIED);
        }

        OrderModel order = new OrderModel();
        order.setStatus(OrderStatusEnum.OPEN);
        order.setTable(table);
        order.setCard(card);
        order.setEstablishment(table.getEstablishment());

        // Snapshot da taxa de serviço na abertura: a comanda guarda o percentual
        // configurado agora, e mudanças posteriores na configuração do
        // estabelecimento não alteram o seu total.
        order.setServiceFeePercentage(OrderTotals.effectivePercentage(order));
        order.setServiceFeePercentageFrozen(true);

        return orderRepository.save(order);
    }

    // ---------------------------------------------------------------------
    // Operações
    // ---------------------------------------------------------------------

    /**
     * Consulta a comanda aberta de um cartão. A leitura não exige cartão
     * ativo, para que uma comanda aberta continue podendo ser resolvida.
     * Transacional para carregar itens e produtos sem depender do
     * open-in-view da requisição HTTP.
     */
    @Transactional
    public GetOrderByCardIdResponse getOrderByCardId(
            String cardId,
            String email,
            String establishmentHeader
    ) {
        UUID establishmentId = requireOrderAccess(email, establishmentHeader);

        CardModel card = cardRepository
                .findByCardCodeAndEstablishmentId(cardId, establishmentId)
                .orElseThrow(() ->
                        new EntityNotFoundException("Card not found")
                );

        // A comanda é encontrada pelo cartão; a mesa vem do próprio pedido.
        OrderModel order = orderRepository
                .findFirstByCard_IdAndStatus(card.getId(), OrderStatusEnum.OPEN)
                .filter(o -> o.getEstablishment().getId().equals(establishmentId))
                .orElseThrow(() ->
                        new EntityNotFoundException(
                                "Card not linked to any table."
                        )
                );

        return toOrderView(order);
    }

    /**
     * Visão da comanda (GET /order/by-card e POST /order/items): itens com o
     * preço congelado e totais pela mesma regra do resumo financeiro
     * ({@link OrderTotals}: percentual congelado, dispensa da taxa e valores
     * gravados no fechamento). Chamado dentro da transação do serviço.
     */
    private GetOrderByCardIdResponse toOrderView(OrderModel order) {
        List<OrderItemsModel> items =
                orderItemsRepository.findAllByOrder_Id(order.getId());

        List<OrderItemResponse> itemResponses = items.stream()
                .map(OrderItemMapper::toResponse)
                .toList();

        OrderTotals totals = OrderTotals.of(order, items);

        return new GetOrderByCardIdResponse(
                order.getId().toString(),
                order.getStatus().name(),
                order.getTable().getNumber(),
                itemResponses,
                totals.subtotal(),
                totals.serviceFeePercentage(),
                totals.serviceFeeAmount(),
                totals.total(),
                order.getCreatedAt(),
                order.getClosedAt(),
                totals.serviceFeeWaived()
        );
    }

    /**
     * POST /order/items: inclui os itens (mesma regra de
     * {@link #addItemsToOrder}) e devolve a visão da comanda, na mesma
     * transação, sem expor a entidade.
     */
    @Transactional
    public GetOrderByCardIdResponse addItems(
            String cardCode,
            UUID tableId,
            List<PedidoDTO> pedidos,
            String email,
            String establishmentHeader
    ) {
        OrderModel order = addItemsToOrder(cardCode, tableId, pedidos, email, establishmentHeader);
        orderItemsRepository.flush();
        return toOrderView(order);
    }

    /**
     * Abre uma comanda para o cartão na mesa. Recusa se o cartão já estiver
     * em uma comanda aberta ou se a mesa já tiver uma.
     */
    @Transactional
    public CreateOrderResponse createOrderByCardId(
            String cardId,
            UUID tableId,
            String email,
            String establishmentHeader
    ) {
        UUID establishmentId = requireOrderAccess(email, establishmentHeader);
        // RESTRICTED: não abre comandas novas.
        accessService.requireOperational(establishmentId);

        TableModel table = lockActiveTable(tableId, establishmentId, "Table not found");

        CardModel card = lockActiveCard(cardId, establishmentId, "Card not found");

        OrderModel savedOrder = resolveOpenOrder(card, table, false);

        return OrderMapper.toCreateResponse(savedOrder);
    }


    @Transactional
    public OrderModel addItemsToOrder(
            String cardCode,
            UUID tableId,
            List<PedidoDTO> pedidos,
            String email,
            String establishmentHeader
    ) {
        UUID establishmentId = requireOrderAccess(email, establishmentHeader);
        // RESTRICTED: não inclui itens, nem em comandas já abertas.
        accessService.requireOperational(establishmentId);

        if (cardCode == null || cardCode.isBlank()) {
            throw new IllegalArgumentException("Card code is required.");
        }

        if (tableId == null) {
            throw new IllegalArgumentException("Table ID is required.");
        }

        if (pedidos == null || pedidos.isEmpty()) {
            throw new IllegalArgumentException("Order must contain at least one item.");
        }

        // Mesa antes do cartão: mesma ordem de lock de createOrderByCardId.
        TableModel table = lockActiveTable(tableId, establishmentId, "Table not found.");

        CardModel card = lockActiveCard(cardCode, establishmentId, "Card not found.");

        // Usa a comanda aberta deste cartão nesta mesa ou abre uma nova.
        OrderModel order = resolveOpenOrder(card, table, true);

        final OrderModel currentOrder = order;

        // Itens deste envio, como foram enviados: viram o ticket da cozinha.
        List<KitchenTicketService.SentItem> sentItems = new ArrayList<>();

        List<OrderItemsModel> orderItems = pedidos.stream()
                .map(pedido -> {
                    if (pedido == null) {
                        throw new IllegalArgumentException(
                                "Order item cannot be null."
                        );
                    }

                    if (pedido.productId() == null) {
                        throw new IllegalArgumentException(
                                "Product ID is required."
                        );
                    }

                    if (pedido.quantity() == null || pedido.quantity() <= 0) {
                        throw new IllegalArgumentException(
                                "Product quantity must be greater than zero."
                        );
                    }

                    ProductModel product =
                            requireActiveProduct(pedido.productId(), establishmentId);

                    sentItems.add(new KitchenTicketService.SentItem(
                            product,
                            pedido.quantity(),
                            KitchenTicketService.normalizeNotes(pedido.notes())
                    ));

                    Optional<OrderItemsModel> existingItem =
                            orderItemsRepository.findByOrderIdAndProductId(
                                    currentOrder.getId(),
                                    product.getId()
                            );

                    if (existingItem.isPresent()) {
                        OrderItemsModel item = existingItem.get();

                        item.setQuantity(
                                item.getQuantity() + pedido.quantity()
                        );

                        return item;
                    }

                    OrderItemsModel orderItem = new OrderItemsModel();
                    orderItem.setProduct(product);
                    orderItem.setOrder(currentOrder);
                    orderItem.setQuantity(pedido.quantity());
                    orderItem.setUnitPrice(product.getPrice());

                    return orderItem;
                })
                .toList();

        orderItemsRepository.saveAll(orderItems);

        recalculateSubtotal(order);

        // Ticket da cozinha deste envio, na mesma transação (sem cozinha: nada).
        // Quem enviou é sempre o usuário autenticado.
        kitchenTickets.registerSend(
                order,
                table,
                card,
                accessService.requireAuthenticatedUser(email),
                sentItems
        );

        return order;
    }


    /**
     * Rota legada de fechamento, mantida por compatibilidade com o Mobile.
     *
     * <p>Só fecha com saldo zero: os pagamentos confirmados precisam somar o
     * total calculado pelo servidor (409 BALANCE_DUE caso contrário). Um
     * pagamento InfiniteTap ainda não conciliado mantém a comanda aberta.
     * Subtotal, taxa e total ficam congelados no fechamento.</p>
     *
     * <p>Mesa e cartão ficam livres automaticamente: a ocupação é derivada
     * dos pedidos OPEN. O pedido é travado para que dois fechamentos
     * simultâneos não passem ambos pela verificação de status.</p>
     *
     * <p>Um pedido de outro estabelecimento responde como não encontrado.</p>
     */
    @Transactional
    public void closeByOrderId(UUID orderId, String email, String establishmentHeader) {
        UUID establishmentId = requireOrderAccess(email, establishmentHeader);

        OrderModel order = orderRepository
                .lockByIdAndEstablishmentId(orderId, establishmentId)
                .orElseThrow(() ->
                        new EntityNotFoundException("Order not found: " + orderId));

        if (order.getStatus() != OrderStatusEnum.OPEN) {
            throw new IllegalStateException("Order is not open: " + orderId);
        }

        // Saldo zero, calculado pelo servidor a partir dos pagamentos.
        OrderTotals totals = paymentService.requireSettled(order);

        order.setSubtotalAmount(totals.subtotal());
        order.setServiceFeePercentage(totals.serviceFeePercentage());
        order.setServiceFeePercentageFrozen(true);
        order.setServiceFeeAmount(totals.serviceFeeAmount());
        order.setTotalAmount(totals.total());
        order.setClosedAt(LocalDateTime.now());
        order.setStatus(OrderStatusEnum.CLOSED);

        // Com o pedido CLOSED, mesa e cartão deixam de estar ocupados.
        orderRepository.save(order);
    }

    /**
     * Cancela uma comanda aberta (OPEN → CANCELED). OWNER e WAITER.
     *
     * <ul>
     *   <li>A comanda é travada (mesmo lock do fechamento e dos pagamentos):
     *       uma confirmação de pagamento e um cancelamento simultâneos nunca
     *       terminam com uma comanda paga e cancelada.</li>
     *   <li>Recusa com pagamento confirmado ou tentativa em andamento
     *       ({@link OrderPaymentService#requireCancelable}). Nada é estornado,
     *       e nenhum pagamento ou item é apagado.</li>
     *   <li>Grava os valores do momento (como o fechamento), quando, quem e o
     *       motivo. Mesa e cartão ficam livres porque a ocupação só considera
     *       comandas OPEN (índices da V2), igual ao fechamento.</li>
     *   <li>Já cancelada: devolve o cancelamento original, sem alterar nada
     *       (idempotente). Fechada: 409 {@code ORDER_CLOSED}.</li>
     * </ul>
     */
    @Transactional
    public OrderCancellationResponse cancelByOrderId(
            UUID orderId,
            String reason,
            String email,
            String establishmentHeader
    ) {
        UUID establishmentId = requireOrderAccess(email, establishmentHeader);

        OrderModel order = orderRepository
                .lockByIdAndEstablishmentId(orderId, establishmentId)
                .orElseThrow(() ->
                        new EntityNotFoundException("Order not found: " + orderId));

        if (order.getStatus() == OrderStatusEnum.CANCELED) {
            return toCancellation(order);
        }

        if (order.getStatus() != OrderStatusEnum.OPEN) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_ORDER_CLOSED,
                    "A comanda já foi fechada e não pode ser cancelada.");
        }

        paymentService.requireCancelable(order);

        OrderTotals totals = paymentService.balance(order).totals();

        order.setSubtotalAmount(totals.subtotal());
        order.setServiceFeePercentage(totals.serviceFeePercentage());
        order.setServiceFeePercentageFrozen(true);
        order.setServiceFeeAmount(totals.serviceFeeAmount());
        order.setTotalAmount(totals.total());
        // Precisão do PostgreSQL (microssegundos): a resposta e as consultas
        // seguintes mostram o mesmo instante.
        order.setCanceledAt(Instant.now().truncatedTo(ChronoUnit.MICROS));
        order.setCanceledBy(accessService.requireAuthenticatedUser(email));
        order.setCancelReason(normalizeReason(reason));
        order.setStatus(OrderStatusEnum.CANCELED);

        OrderModel saved = orderRepository.save(order);

        // Tickets ainda em produção aparecem como cancelados na cozinha.
        kitchenTickets.cancelForOrder(saved);

        return toCancellation(saved);
    }

    private static String normalizeReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return null;
        }
        String trimmed = reason.trim();
        if (trimmed.length() > 255) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR,
                    "O motivo pode ter no máximo 255 caracteres.");
        }
        return trimmed;
    }

    private OrderCancellationResponse toCancellation(OrderModel order) {
        // Valores gravados no cancelamento; sem eles (linha CANCELED antiga),
        // o cálculo pelos itens, que continuam na comanda.
        OrderTotals totals = paymentService.balance(order).totals();
        UserModel canceledBy = order.getCanceledBy();

        return new OrderCancellationResponse(
                order.getId(),
                order.getStatus(),
                order.getTable().getNumber(),
                order.getCard() != null ? order.getCard().getCardCode() : null,
                order.getCreatedAt(),
                order.getCanceledAt(),
                canceledBy != null ? canceledBy.getId() : null,
                canceledBy != null ? canceledBy.getName() : null,
                order.getCancelReason(),
                totals.subtotal(),
                totals.serviceFeePercentage(),
                totals.serviceFeeWaived(),
                totals.serviceFeeAmount(),
                totals.total()
        );
    }


    @Transactional
    public void deleteItemById(UUID itemId, String email, String establishmentHeader) {
        deleteItemById(itemId, null, email, establishmentHeader);
    }

    /** Remove o item (WAITER/OWNER) e registra a auditoria com snapshot e motivo opcional. */
    @Transactional
    public void deleteItemById(UUID itemId, String reason, String email, String establishmentHeader) {
        UUID establishmentId = requireOrderAccess(email, establishmentHeader);

        OrderItemsModel item = orderItemsRepository
                .findByIdAndOrder_Establishment_Id(itemId, establishmentId)
                .orElseThrow(() ->
                        new EntityNotFoundException("Order item not found"));

        // WAITER e OWNER removem itens de comanda aberta. A comanda é travada
        // para serializar com os pagamentos.
        OrderModel order = orderRepository
                .lockByIdAndEstablishmentId(item.getOrder().getId(), establishmentId)
                .orElseThrow(() -> new EntityNotFoundException("Order not found"));

        if (order.getStatus() != OrderStatusEnum.OPEN) {
            throw new IllegalStateException(
                    "Cannot delete items from a closed order.");
        }

        paymentService.auditItemRemoval(order, item, accessService.requireAuthenticatedUser(email), reason);
        orderItemsRepository.delete(item);
        orderItemsRepository.flush();

        // O total não pode ficar abaixo do já pago ou aguardando conciliação.
        paymentService.requireTotalCoversPayments(order);

        recalculateSubtotal(order);
    }


    private void recalculateSubtotal(OrderModel order) {
        BigDecimal subtotal = orderItemsRepository
                .findAllByOrder_Id(order.getId())
                .stream()
                .map(item -> item.getUnitPrice()
                        .multiply(BigDecimal.valueOf(item.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);

        order.setSubtotalAmount(subtotal);
        orderRepository.save(order);
    }
}
