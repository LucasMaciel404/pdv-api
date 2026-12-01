package com.lucasmaciel404.pdv_api.service.kitchen;

import com.lucasmaciel404.pdv_api.dto.enums.model.KitchenTicketStatusEnum;
import com.lucasmaciel404.pdv_api.dto.response.KitchenTicketPageResponse;
import com.lucasmaciel404.pdv_api.dto.response.KitchenTicketResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.exception.ErrorCodes;
import com.lucasmaciel404.pdv_api.model.CardModel;
import com.lucasmaciel404.pdv_api.model.KitchenModel;
import com.lucasmaciel404.pdv_api.model.KitchenTicketItemModel;
import com.lucasmaciel404.pdv_api.model.KitchenTicketModel;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.ProductModel;
import com.lucasmaciel404.pdv_api.model.TableModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.realtime.KitchenTicketRealtimeEvent;
import com.lucasmaciel404.pdv_api.repository.KitchenRepository;
import com.lucasmaciel404.pdv_api.repository.KitchenTicketRepository;
import com.lucasmaciel404.pdv_api.service.notification.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Tickets de produção da cozinha.
 *
 * <ul>
 *   <li><b>Envio</b> ({@link #registerSend}): cada inclusão de itens em uma
 *       comanda (POST /order/items) gera um ticket só com os itens daquele
 *       envio, na mesma transação da inclusão. Sem cozinha configurada nada é
 *       criado. O número do ticket vem do contador da cozinha, com a linha da
 *       cozinha travada: a ordem da fila é persistente e estável mesmo com
 *       envios simultâneos.</li>
 *   <li><b>Estados</b> ({@link #changeStatus}): somente OWNER e KITCHEN;
 *       transições validadas por {@link KitchenTicketStatusEnum#canMoveTo}.
 *       O ticket é travado; repetir o estado atual não altera nada
 *       (idempotente). A passagem para READY cria, na mesma transação, a
 *       notificação de quem enviou.</li>
 *   <li><b>Cancelamento</b> ({@link #cancelForOrder}): a comanda cancelada
 *       cancela os tickets ainda em produção.</li>
 *   <li>Eventos de tempo real só são entregues depois do commit
 *       ({@code RealtimePublisher}).</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class KitchenTicketService {

    public static final String CODE_TICKET_NOT_FOUND = "KITCHEN_TICKET_NOT_FOUND";
    public static final String CODE_INVALID_TICKET_STATUS = "INVALID_TICKET_STATUS";
    public static final String CODE_INVALID_TICKET_TRANSITION = "INVALID_TICKET_TRANSITION";
    public static final String CODE_TICKET_CANCELED = "KITCHEN_TICKET_CANCELED";

    static final int MAX_PAGE_SIZE = 100;
    static final int MAX_NOTES_LENGTH = 255;

    private final KitchenService kitchenService;
    private final KitchenRepository kitchenRepository;
    private final KitchenTicketRepository ticketRepository;
    private final NotificationService notificationService;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** Um item do envio, já validado pela inclusão na comanda. */
    public record SentItem(ProductModel product, int quantity, String notes) {
    }

    // ---------------------------------------------------------------------
    // Envio (chamado por OrderService, dentro da transação da inclusão)
    // ---------------------------------------------------------------------

    /**
     * Cria o ticket do envio. Itens repetidos no mesmo envio (mesmo produto e
     * mesma observação) são somados; a ordem é a do envio.
     *
     * @return o ticket criado, ou null se o estabelecimento não tem cozinha
     */
    @Transactional
    public KitchenTicketResponse registerSend(
            OrderModel order,
            TableModel table,
            CardModel card,
            UserModel sender,
            List<SentItem> sentItems
    ) {
        UUID establishmentId = order.getEstablishment().getId();

        KitchenModel kitchen = kitchenRepository.lockByEstablishmentId(establishmentId).orElse(null);
        if (kitchen == null || sentItems.isEmpty()) {
            return null;
        }

        long number = kitchen.getNextTicketNumber();
        kitchen.setNextTicketNumber(number + 1);

        Instant now = now();
        KitchenTicketModel ticket = new KitchenTicketModel();
        ticket.setKitchen(kitchen);
        ticket.setEstablishment(order.getEstablishment());
        ticket.setOrder(order);
        ticket.setTicketNumber(number);
        ticket.setTableNumber(table != null ? table.getNumber() : null);
        ticket.setCardCode(card != null ? card.getCardCode() : null);
        ticket.setSentBy(sender);
        ticket.setSentByName(truncate(sender.getName(), 100));
        ticket.setSentAt(now);
        ticket.setStatus(KitchenTicketStatusEnum.RECEIVED);
        ticket.setStatusChangedAt(now);

        int position = 0;
        for (SentItem item : merge(sentItems)) {
            KitchenTicketItemModel snapshot = new KitchenTicketItemModel();
            snapshot.setTicket(ticket);
            snapshot.setPosition(position++);
            snapshot.setProductId(item.product().getId());
            snapshot.setProductName(item.product().getName());
            snapshot.setQuantity(item.quantity());
            snapshot.setNotes(item.notes());
            ticket.getItems().add(snapshot);
        }

        KitchenTicketModel saved = ticketRepository.save(ticket);
        KitchenTicketResponse response = toResponse(saved);
        events.publishEvent(new KitchenTicketRealtimeEvent(
                KitchenTicketRealtimeEvent.TICKET_CREATED, establishmentId, response, now));
        return response;
    }

    /** Observação do item: sem espaços nas pontas, vazia vira null, até 255 caracteres. */
    public static String normalizeNotes(String notes) {
        if (notes == null || notes.isBlank()) {
            return null;
        }
        String trimmed = notes.trim();
        if (trimmed.length() > MAX_NOTES_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR,
                    "A observação do item pode ter no máximo " + MAX_NOTES_LENGTH + " caracteres.");
        }
        return trimmed;
    }

    private static List<SentItem> merge(List<SentItem> items) {
        Map<String, SentItem> merged = new LinkedHashMap<>();
        for (SentItem item : items) {
            String key = item.product().getId() + "|" + Objects.toString(item.notes(), "");
            merged.merge(key, item, (a, b) -> new SentItem(a.product(), a.quantity() + b.quantity(), a.notes()));
        }
        return new ArrayList<>(merged.values());
    }

    // ---------------------------------------------------------------------
    // Cancelamento da comanda (chamado por OrderService)
    // ---------------------------------------------------------------------

    /**
     * Cancela os tickets ainda em produção (RECEIVED, IN_PREPARATION) da
     * comanda. Tickets READY continuam READY: o preparo já terminou.
     */
    @Transactional
    public void cancelForOrder(OrderModel order) {
        List<KitchenTicketModel> active =
                ticketRepository.lockByOrderAndStatusIn(order.getId(), KitchenTicketStatusEnum.ACTIVE);
        if (active.isEmpty()) {
            return;
        }

        Instant now = now();
        Map<UUID, List<KitchenTicketItemModel>> items = loadItems(active);
        for (KitchenTicketModel ticket : active) {
            ticket.setStatus(KitchenTicketStatusEnum.CANCELED);
            ticket.setStatusChangedAt(now);
            ticket.setCanceledAt(now);
            KitchenTicketResponse response = toResponse(ticket, items.getOrDefault(ticket.getId(), List.of()));
            events.publishEvent(new KitchenTicketRealtimeEvent(
                    KitchenTicketRealtimeEvent.TICKET_UPDATED, order.getEstablishment().getId(), response, now));
        }
        ticketRepository.saveAll(active);
    }

    // ---------------------------------------------------------------------
    // Fila e detalhes (OWNER e KITCHEN)
    // ---------------------------------------------------------------------

    /**
     * Fila da cozinha nos estados pedidos, ordenada por ticketNumber
     * (ascendente: ordem de chegada; descendente: mais recentes primeiro).
     * Sem estados: RECEIVED e IN_PREPARATION.
     */
    @Transactional(readOnly = true)
    public KitchenTicketPageResponse queue(
            UUID establishmentId,
            Collection<KitchenTicketStatusEnum> statuses,
            int page,
            int size,
            Sort.Direction direction,
            String email
    ) {
        kitchenService.requireRole(email, establishmentId, KitchenService.KITCHEN_OPERATORS);
        KitchenModel kitchen = kitchenService.requireKitchen(establishmentId);

        if (page < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR,
                    "page deve ser maior ou igual a zero.");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR,
                    "size deve estar entre 1 e " + MAX_PAGE_SIZE + ".");
        }

        Set<KitchenTicketStatusEnum> filter = statuses == null || statuses.isEmpty()
                ? KitchenTicketStatusEnum.ACTIVE
                : EnumSet.copyOf(statuses);
        Sort.Direction order = direction != null ? direction : Sort.Direction.ASC;

        Page<UUID> ids = ticketRepository.findQueueIds(
                kitchen.getId(), filter, PageRequest.of(page, size, Sort.by(order, "ticketNumber")));

        Map<UUID, KitchenTicketModel> byId = ids.isEmpty()
                ? Map.of()
                : ticketRepository.findWithItemsByIdIn(ids.getContent()).stream()
                        .collect(Collectors.toMap(KitchenTicketModel::getId, Function.identity()));

        List<KitchenTicketResponse> content = ids.getContent().stream()
                .map(byId::get)
                .filter(Objects::nonNull)
                .map(KitchenTicketService::toResponse)
                .toList();

        return new KitchenTicketPageResponse(
                content, page, size, ids.getTotalElements(), ids.getTotalPages(), ids.hasNext());
    }

    @Transactional(readOnly = true)
    public KitchenTicketResponse get(UUID establishmentId, UUID ticketId, String email) {
        kitchenService.requireRole(email, establishmentId, KitchenService.KITCHEN_OPERATORS);
        return ticketRepository.findWithItems(ticketId, establishmentId)
                .map(KitchenTicketService::toResponse)
                .orElseThrow(KitchenTicketService::notFound);
    }

    // ---------------------------------------------------------------------
    // Estados de produção (OWNER e KITCHEN)
    // ---------------------------------------------------------------------

    @Transactional
    public KitchenTicketResponse changeStatus(
            UUID establishmentId,
            UUID ticketId,
            KitchenTicketStatusEnum target,
            String email
    ) {
        UserEstablishment link = kitchenService.requireRole(email, establishmentId, KitchenService.KITCHEN_OPERATORS);

        if (target == null || !KitchenTicketStatusEnum.KITCHEN_TARGETS.contains(target)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CODE_INVALID_TICKET_STATUS,
                    "Estado inválido. Use IN_PREPARATION ou READY.");
        }

        KitchenTicketModel ticket = ticketRepository.lockByIdAndEstablishmentId(ticketId, establishmentId)
                .orElseThrow(KitchenTicketService::notFound);

        // Repetição (outro dispositivo ou retentativa): nada muda, nada é notificado.
        if (ticket.getStatus() == target) {
            return toResponse(ticket, loadItems(List.of(ticket)).getOrDefault(ticket.getId(), List.of()));
        }

        if (ticket.getStatus() == KitchenTicketStatusEnum.CANCELED) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_TICKET_CANCELED,
                    "O ticket foi cancelado junto com a comanda.");
        }

        if (!ticket.getStatus().canMoveTo(target)) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_INVALID_TICKET_TRANSITION,
                    "Não é possível mudar o ticket de " + ticket.getStatus() + " para " + target + ".");
        }

        Instant now = now();
        UserModel actor = link.getUser();
        ticket.setStatus(target);
        ticket.setStatusChangedAt(now);
        if (target == KitchenTicketStatusEnum.IN_PREPARATION) {
            ticket.setPreparationStartedAt(now);
            ticket.setPreparationStartedBy(actor);
        } else {
            ticket.setReadyAt(now);
            ticket.setReadyBy(actor);
        }
        ticketRepository.save(ticket);

        if (target == KitchenTicketStatusEnum.READY) {
            notificationService.notifyOrderReady(ticket);
        }

        KitchenTicketResponse response =
                toResponse(ticket, loadItems(List.of(ticket)).getOrDefault(ticket.getId(), List.of()));
        events.publishEvent(new KitchenTicketRealtimeEvent(
                KitchenTicketRealtimeEvent.TICKET_UPDATED, establishmentId, response, now));
        return response;
    }

    // ---------------------------------------------------------------------

    /** Itens dos tickets informados em uma única consulta. */
    private Map<UUID, List<KitchenTicketItemModel>> loadItems(List<KitchenTicketModel> tickets) {
        List<UUID> ids = tickets.stream().map(KitchenTicketModel::getId).toList();
        return ticketRepository.findWithItemsByIdIn(ids).stream()
                .collect(Collectors.toMap(KitchenTicketModel::getId, KitchenTicketModel::getItems));
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, CODE_TICKET_NOT_FOUND, "Ticket da cozinha não encontrado.");
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    static KitchenTicketResponse toResponse(KitchenTicketModel ticket) {
        return toResponse(ticket, ticket.getItems());
    }

    static KitchenTicketResponse toResponse(KitchenTicketModel ticket, List<KitchenTicketItemModel> items) {
        return new KitchenTicketResponse(
                ticket.getId(),
                ticket.getTicketNumber(),
                ticket.getOrder().getId(),
                ticket.getEstablishment().getId(),
                ticket.getTableNumber(),
                ticket.getCardCode(),
                ticket.getSentBy().getId(),
                ticket.getSentByName(),
                ticket.getSentAt(),
                ticket.getStatus(),
                ticket.getStatusChangedAt(),
                ticket.getPreparationStartedAt(),
                ticket.getReadyAt(),
                ticket.getCanceledAt(),
                items.stream()
                        .map(item -> new KitchenTicketResponse.Item(
                                item.getProductId(),
                                item.getProductName(),
                                item.getQuantity(),
                                item.getNotes()))
                        .toList()
        );
    }
}
