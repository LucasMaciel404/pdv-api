package com.lucasmaciel404.pdv_api.service.subscription;

import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;

/**
 * Sincroniza com a Stripe as assinaturas migradas pela V4, que ainda não
 * tiveram nenhum estado real confirmado (marcador de migração).
 *
 * O estado consultado é aplicado como um evento criado no instante da
 * consulta (relógio do servidor), pelo mesmo fluxo idempotente e ordenado dos
 * webhooks. Se a assinatura estiver past_due, a carência conta a partir da
 * consulta, já que o início real da inadimplência não é conhecido.
 *
 * Se a consulta falhar ou a assinatura não existir na Stripe, nada é
 * alterado: a assinatura continua "unverified" (RESTRICTED).
 */
@Service
@RequiredArgsConstructor
public class LegacySubscriptionSyncService {

    private static final Logger LOGGER = LoggerFactory.getLogger(LegacySubscriptionSyncService.class);

    public enum Result { SYNCED, NOT_FOUND, FAILED, ALREADY_VERIFIED }

    private final EstablishmentSubscriptionRepository subscriptionRepository;
    private final StripeSubscriptionGateway subscriptionGateway;
    private final StripeSubscriptionSyncService syncService;
    private final Clock clock;

    /** Sincroniza todas as assinaturas migradas ainda não confirmadas. */
    public Map<Result, Integer> syncAllUnverified() {
        Map<Result, Integer> totals = new EnumMap<>(Result.class);
        subscriptionRepository.findAll().stream()
                .filter(SubscriptionPolicy::isUnverified)
                .forEach(s -> totals.merge(sync(s), 1, Integer::sum));
        LOGGER.info("Sincronização de assinaturas migradas: {}", totals);
        return totals;
    }

    public Result sync(EstablishmentSubscription subscription) {
        if (!SubscriptionPolicy.isUnverified(subscription)) {
            return Result.ALREADY_VERIFIED;
        }

        StripeSubscriptionGateway.Result remote =
                subscriptionGateway.retrieve(subscription.getStripeSubscriptionId());

        return switch (remote.status()) {
            case FOUND -> {
                Instant now = Instant.now(clock);
                syncService.apply(
                        "sync:" + subscription.getStripeSubscriptionId() + ":" + now.toEpochMilli(),
                        "subscription.sync",
                        now,
                        remote.snapshot()
                );
                yield Result.SYNCED;
            }
            case NOT_FOUND -> {
                LOGGER.warn("Assinatura migrada {} não existe na Stripe; mantida como não confirmada.",
                        subscription.getStripeSubscriptionId());
                yield Result.NOT_FOUND;
            }
            case FAILED -> Result.FAILED;
        };
    }
}
