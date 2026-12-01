package com.lucasmaciel404.pdv_api.service.notification;

import com.lucasmaciel404.pdv_api.dto.enums.model.NotificationTypeEnum;
import com.lucasmaciel404.pdv_api.dto.response.NotificationPageResponse;
import com.lucasmaciel404.pdv_api.dto.response.NotificationResponse;
import com.lucasmaciel404.pdv_api.dto.response.UnreadNotificationsResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.exception.ErrorCodes;
import com.lucasmaciel404.pdv_api.model.KitchenTicketModel;
import com.lucasmaciel404.pdv_api.model.NotificationModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.realtime.NotificationRealtimeEvent;
import com.lucasmaciel404.pdv_api.repository.NotificationRepository;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * Notificações persistentes por usuário e estabelecimento.
 *
 * <ul>
 *   <li>Criadas somente pelo servidor: hoje, ORDER_READY quando a cozinha
 *       marca um ticket como pronto. O destinatário é quem enviou os itens
 *       ({@code kitchen_tickets.sent_by}, o usuário autenticado no envio),
 *       nunca um id informado pelo cliente.</li>
 *   <li>Sem duplicidade: verificação antes de gravar e índice único
 *       {@code uk_notifications_ticket_event} (destinatário, tipo, ticket).</li>
 *   <li>Leitura e marcação: só as do próprio usuário, no estabelecimento do
 *       contexto ({@code X-Establishment-Id}). Notificação de outro usuário ou
 *       estabelecimento responde 404.</li>
 *   <li>O aviso em tempo real é entregue depois do commit; a lista pela API é
 *       a fonte da verdade.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class NotificationService {

    public static final String CODE_NOTIFICATION_NOT_FOUND = "NOTIFICATION_NOT_FOUND";

    static final int MAX_PAGE_SIZE = 100;

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final NotificationRepository notificationRepository;
    private final EstablishmentContextResolver contextResolver;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    // ---------------------------------------------------------------------
    // Criação (dentro da transação da mudança de estado do ticket)
    // ---------------------------------------------------------------------

    /** Notifica quem enviou o ticket de que ele está pronto. Idempotente por ticket. */
    @Transactional
    public void notifyOrderReady(KitchenTicketModel ticket) {
        UserModel recipient = ticket.getSentBy();
        if (notificationRepository.existsByRecipientUserIdAndTypeAndTicketId(
                recipient.getId(), NotificationTypeEnum.ORDER_READY, ticket.getId())) {
            return;
        }

        NotificationModel notification = new NotificationModel();
        notification.setRecipientUserId(recipient.getId());
        notification.setEstablishmentId(ticket.getEstablishment().getId());
        notification.setType(NotificationTypeEnum.ORDER_READY);
        notification.setTicketId(ticket.getId());
        notification.setOrderId(ticket.getOrder().getId());
        notification.setTicketNumber(ticket.getTicketNumber());
        notification.setTableNumber(ticket.getTableNumber());
        notification.setCardCode(ticket.getCardCode());
        notification.setMessage(readyMessage(ticket));
        notification.setCreatedAt(now());

        NotificationModel saved = notificationRepository.saveAndFlush(notification);
        long unread = notificationRepository.countByRecipientUserIdAndEstablishmentIdAndReadAtIsNull(
                recipient.getId(), saved.getEstablishmentId());

        publish(recipient.getEmail(), NotificationRealtimeEvent.NOTIFICATION_CREATED,
                saved.getEstablishmentId(), toResponse(saved), unread);
    }

    static String readyMessage(KitchenTicketModel ticket) {
        StringBuilder message = new StringBuilder("Pedido #").append(ticket.getTicketNumber()).append(" pronto");
        if (ticket.getTableNumber() != null) {
            message.append(" - Mesa ").append(ticket.getTableNumber());
        }
        if (ticket.getCardCode() != null) {
            message.append(" - Cartão ").append(ticket.getCardCode());
        }
        String text = message.append('.').toString();
        return text.length() <= 255 ? text : text.substring(0, 255);
    }

    // ---------------------------------------------------------------------
    // Consulta e leitura (usuário autenticado)
    // ---------------------------------------------------------------------

    @Transactional(readOnly = true)
    public NotificationPageResponse list(
            String email,
            String establishmentHeader,
            boolean unreadOnly,
            int page,
            int size
    ) {
        UserEstablishment link = contextResolver.resolve(email, establishmentHeader);
        UUID userId = link.getUser().getId();
        UUID establishmentId = link.getEstablishment().getId();

        if (page < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR,
                    "page deve ser maior ou igual a zero.");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR,
                    "size deve estar entre 1 e " + MAX_PAGE_SIZE + ".");
        }

        Pageable pageable = PageRequest.of(page, size, NEWEST_FIRST);
        Page<NotificationModel> result = unreadOnly
                ? notificationRepository.findByRecipientUserIdAndEstablishmentIdAndReadAtIsNull(
                        userId, establishmentId, pageable)
                : notificationRepository.findByRecipientUserIdAndEstablishmentId(userId, establishmentId, pageable);

        long unread = notificationRepository
                .countByRecipientUserIdAndEstablishmentIdAndReadAtIsNull(userId, establishmentId);

        return new NotificationPageResponse(
                result.getContent().stream().map(NotificationService::toResponse).toList(),
                page,
                size,
                result.getTotalElements(),
                result.getTotalPages(),
                result.hasNext(),
                unread
        );
    }

    @Transactional(readOnly = true)
    public UnreadNotificationsResponse unreadCount(String email, String establishmentHeader) {
        UserEstablishment link = contextResolver.resolve(email, establishmentHeader);
        return new UnreadNotificationsResponse(notificationRepository
                .countByRecipientUserIdAndEstablishmentIdAndReadAtIsNull(
                        link.getUser().getId(), link.getEstablishment().getId()));
    }

    /** Marca uma notificação como lida. Já lida: devolve como está (idempotente). */
    @Transactional
    public NotificationResponse markRead(UUID notificationId, String email, String establishmentHeader) {
        UserEstablishment link = contextResolver.resolve(email, establishmentHeader);
        UUID userId = link.getUser().getId();
        UUID establishmentId = link.getEstablishment().getId();

        NotificationModel notification = notificationRepository
                .findByIdAndRecipientUserIdAndEstablishmentId(notificationId, userId, establishmentId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, CODE_NOTIFICATION_NOT_FOUND,
                        "Notificação não encontrada."));

        if (notification.getReadAt() != null) {
            return toResponse(notification);
        }

        notification.setReadAt(now());
        NotificationModel saved = notificationRepository.saveAndFlush(notification);
        long unread = notificationRepository
                .countByRecipientUserIdAndEstablishmentIdAndReadAtIsNull(userId, establishmentId);

        NotificationResponse response = toResponse(saved);
        // Outros dispositivos do mesmo usuário atualizam o indicador.
        publish(link.getUser().getEmail(), NotificationRealtimeEvent.NOTIFICATION_READ,
                establishmentId, response, unread);
        return response;
    }

    /** Marca todas como lidas no estabelecimento do contexto. */
    @Transactional
    public UnreadNotificationsResponse markAllRead(String email, String establishmentHeader) {
        UserEstablishment link = contextResolver.resolve(email, establishmentHeader);
        UUID userId = link.getUser().getId();
        UUID establishmentId = link.getEstablishment().getId();

        int updated = notificationRepository.markAllRead(userId, establishmentId, now());
        if (updated > 0) {
            publish(link.getUser().getEmail(), NotificationRealtimeEvent.NOTIFICATIONS_READ_ALL,
                    establishmentId, null, 0);
        }
        return new UnreadNotificationsResponse(0);
    }

    // ---------------------------------------------------------------------

    private void publish(
            String recipientEmail,
            String event,
            UUID establishmentId,
            NotificationResponse notification,
            long unreadCount
    ) {
        events.publishEvent(new NotificationRealtimeEvent.Delivery(
                recipientEmail,
                new NotificationRealtimeEvent(event, establishmentId, notification, unreadCount, now())
        ));
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    public static NotificationResponse toResponse(NotificationModel notification) {
        return new NotificationResponse(
                notification.getId(),
                notification.getType(),
                notification.getEstablishmentId(),
                notification.getTicketId(),
                notification.getTicketNumber(),
                notification.getOrderId(),
                notification.getTableNumber(),
                notification.getCardCode(),
                notification.getMessage(),
                notification.getCreatedAt(),
                notification.getReadAt(),
                notification.getReadAt() != null
        );
    }
}
