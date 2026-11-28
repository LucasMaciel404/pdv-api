package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.service.subscription.StripeSubscriptionMapper;
import com.lucasmaciel404.pdv_api.service.subscription.StripeSubscriptionSyncService;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.model.Event;
import com.stripe.model.Subscription;
import com.stripe.net.Webhook;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * Webhook da Stripe. A assinatura pertence ao estabelecimento: os eventos
 * customer.subscription.* (status, período pago, cancelamento ao fim do
 * período e inadimplência) são aplicados de forma idempotente e ordenada por
 * {@link StripeSubscriptionSyncService}. O indicador antigo do usuário não é
 * mais atualizado.
 *
 * <ul>
 *   <li>Assinatura inválida: 400 (a Stripe não reenvia um payload adulterado).</li>
 *   <li>Falha ao aplicar: 500, para a Stripe reenviar; o reenvio é seguro.</li>
 * </ul>
 */
@RestController
@RequestMapping("/stripe")
@RequiredArgsConstructor
public class StripeWebhookController {

    private static final Logger LOGGER = LoggerFactory.getLogger(StripeWebhookController.class);

    private final StripeSubscriptionSyncService subscriptionSync;

    @Value("${stripe.webhook-secret}")
    private String endpointSecret;

    @PostMapping("/webhook")
    public ResponseEntity<String> handleWebhook(
            @RequestBody String payload,
            @RequestHeader("Stripe-Signature") String sigHeader
    ) {
        Event event;
        try {
            event = Webhook.constructEvent(payload, sigHeader, endpointSecret);
        } catch (SignatureVerificationException | RuntimeException e) {
            LOGGER.warn("Webhook da Stripe recusado: assinatura ou payload inválido.");
            return ResponseEntity.badRequest().build();
        }

        if (!event.getType().startsWith("customer.subscription.")) {
            LOGGER.debug("Evento da Stripe ignorado: {}", event.getType());
            return ResponseEntity.ok().build();
        }

        try {
            var deserializer = event.getDataObjectDeserializer();
            Subscription subscription = deserializer.getObject().isPresent()
                    ? (Subscription) deserializer.getObject().get()
                    : (Subscription) deserializer.deserializeUnsafe();

            StripeSubscriptionSyncService.Outcome outcome = subscriptionSync.apply(
                    event.getId(),
                    event.getType(),
                    Instant.ofEpochSecond(event.getCreated()),
                    StripeSubscriptionMapper.snapshotOf(subscription)
            );

            LOGGER.info("Evento {} ({}): {}", event.getId(), event.getType(), outcome);
            return ResponseEntity.ok().build();
        } catch (Exception e) {
            LOGGER.error("Falha ao aplicar o evento {} da Stripe.", event.getId(), e);
            return ResponseEntity.internalServerError().build();
        }
    }
}
