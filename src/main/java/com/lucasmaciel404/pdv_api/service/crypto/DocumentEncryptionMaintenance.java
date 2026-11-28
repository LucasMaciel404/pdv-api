package com.lucasmaciel404.pdv_api.service.crypto;

import com.lucasmaciel404.pdv_api.model.EstablishmentInfinitePayConfig;
import com.lucasmaciel404.pdv_api.model.OrderPaymentModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentInfinitePayConfigRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * Converte documentos antigos em texto para o formato criptografado e
 * recriptografa os de chaves antigas com a chave ativa (rotação).
 *
 * <p>Roda na inicialização só com {@code DOCUMENT_ENCRYPTION_MIGRATE_ON_STARTUP=true}
 * e com a criptografia configurada. Idempotente: valores já na chave ativa não
 * mudam. O log traz apenas contagens.</p>
 */
@Service
@RequiredArgsConstructor
public class DocumentEncryptionMaintenance {

    private static final Logger LOGGER = LoggerFactory.getLogger(DocumentEncryptionMaintenance.class);

    private final DocumentCipher cipher;
    private final EstablishmentInfinitePayConfigRepository configRepository;
    private final OrderPaymentRepository paymentRepository;
    private final com.lucasmaciel404.pdv_api.repository.OrderPaymentDeviceIncidentRepository incidentRepository;

    /** @return quantidade de valores alterados */
    @Transactional
    public int reencryptAll() {
        if (!cipher.available()) {
            throw new IllegalStateException("Criptografia de documentos não configurada; nada foi alterado.");
        }
        int changed = 0;
        for (EstablishmentInfinitePayConfig config : configRepository.findAll()) {
            changed += convert(config.getDocNumber(), config.getEstablishment().getId(), config::setDocNumber);
        }
        for (OrderPaymentModel payment : paymentRepository.findAll()) {
            UUID establishmentId = payment.getEstablishment().getId();
            changed += convert(payment.getSentDocNumber(), establishmentId, payment::setSentDocNumber);
            changed += convert(payment.getMerchantDocument(), establishmentId, payment::setMerchantDocument);
        }
        // Retornos tardios ou divergentes (V10).
        for (var incident : incidentRepository.findAll()) {
            changed += convert(incident.getMerchantDocument(), incident.getEstablishment().getId(),
                    incident::setMerchantDocument);
        }
        LOGGER.info("Documentos convertidos ou recriptografados: {}", changed);
        return changed;
    }

    private int convert(String stored, UUID establishmentId, Consumer<String> setter) {
        if (stored == null || !cipher.needsReencryption(stored)) {
            return 0;
        }
        String plaintext = DocumentCipher.isEncrypted(stored) ? cipher.decrypt(stored, establishmentId) : stored;
        setter.accept(cipher.encrypt(plaintext, establishmentId));
        return 1;
    }

    @Service
    @RequiredArgsConstructor
    @ConditionalOnProperty(name = "documents.encryption.migrate-on-startup", havingValue = "true")
    static class OnStartup {
        private final DocumentEncryptionMaintenance maintenance;

        @EventListener(ApplicationReadyEvent.class)
        public void run() {
            maintenance.reencryptAll();
        }
    }
}
