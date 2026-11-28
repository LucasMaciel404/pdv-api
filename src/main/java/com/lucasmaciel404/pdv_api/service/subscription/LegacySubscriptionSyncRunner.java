package com.lucasmaciel404.pdv_api.service.subscription;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Sincroniza as assinaturas migradas na inicialização, somente quando
 * STRIPE_LEGACY_SYNC_ON_STARTUP=true. Falhas não impedem a aplicação de subir.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "stripe.legacy-sync.on-startup", havingValue = "true")
public class LegacySubscriptionSyncRunner {

    private final LegacySubscriptionSyncService legacySync;

    @EventListener(ApplicationReadyEvent.class)
    public void syncOnStartup() {
        legacySync.syncAllUnverified();
    }
}
