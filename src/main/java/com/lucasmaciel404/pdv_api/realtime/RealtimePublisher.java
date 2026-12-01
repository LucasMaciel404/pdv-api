package com.lucasmaciel404.pdv_api.realtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Entrega os eventos de tempo real somente depois do commit da transação
 * que os gerou: uma operação desfeita nunca chega aos dispositivos.
 *
 * O tempo real é só um aviso: a fonte da verdade continua sendo a API REST.
 * Uma falha de entrega é registrada e não afeta a operação já confirmada;
 * o cliente recupera o estado pela API ao reconectar.
 */
@Component
public class RealtimePublisher {

    private static final Logger LOGGER = LoggerFactory.getLogger(RealtimePublisher.class);

    private final SimpMessagingTemplate messaging;

    public RealtimePublisher(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onKitchenTicket(KitchenTicketRealtimeEvent event) {
        try {
            messaging.convertAndSend(RealtimeDestinations.kitchenTopic(event.establishmentId()), event);
        } catch (RuntimeException e) {
            LOGGER.warn("Falha ao publicar {} do ticket {}: {}",
                    event.event(), event.ticket().id(), e.getMessage());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onNotification(NotificationRealtimeEvent.Delivery delivery) {
        try {
            messaging.convertAndSendToUser(
                    delivery.recipientEmail(),
                    RealtimeDestinations.NOTIFICATIONS_QUEUE,
                    delivery.payload()
            );
        } catch (RuntimeException e) {
            // Sem e-mail no log: só o tipo e o id.
            LOGGER.warn("Falha ao publicar {} da notificação {}: {}",
                    delivery.payload().event(),
                    delivery.payload().notification() != null ? delivery.payload().notification().id() : null,
                    e.getMessage());
        }
    }
}
