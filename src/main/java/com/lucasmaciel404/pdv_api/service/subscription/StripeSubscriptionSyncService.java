package com.lucasmaciel404.pdv_api.service.subscription;

import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;
import com.lucasmaciel404.pdv_api.model.StripeEventRecord;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.repository.StripeEventRecordRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Aplica eventos {@code customer.subscription.*} da Stripe à assinatura do
 * estabelecimento.
 *
 * <ul>
 *   <li><b>Repetidos:</b> cada {@code event.id} é processado uma única vez
 *   (tabela stripe_events).</li>
 *   <li><b>Fora de ordem:</b> o status só muda por um evento criado no mesmo
 *   instante ou depois do evento que definiu o status atual
 *   ({@code event.created}, horário da Stripe). Um evento antigo nunca
 *   sobrescreve um mais novo.</li>
 *   <li><b>Início da inadimplência:</b> {@code pastDueSince} é o horário do
 *   primeiro evento past_due desde a última vez em que a assinatura estava
 *   regular. Um evento past_due atrasado pode antecipar esse início; um
 *   evento regular atrasado posterior a ele o empurra para frente, para o
 *   início conhecido mais seguro (o evento que definiu o status atual).</li>
 * </ul>
 *
 * A associação com o estabelecimento vem da assinatura já registrada ou do
 * metadata {@code establishmentId} da assinatura. Sem nenhum dos dois, o
 * evento é registrado como UNMAPPED e nada é presumido.
 */
@Service
@RequiredArgsConstructor
public class StripeSubscriptionSyncService {

    public static final String METADATA_ESTABLISHMENT_ID = "establishmentId";

    private static final Logger LOGGER = LoggerFactory.getLogger(StripeSubscriptionSyncService.class);
    private static final String PAST_DUE = "past_due";

    private final EstablishmentSubscriptionRepository subscriptionRepository;
    private final StripeEventRecordRepository eventRepository;
    private final EstablishmentRepository establishmentRepository;
    private final Clock clock;

    public enum Outcome { APPLIED, ADJUSTED, IGNORED_OUT_OF_ORDER, DUPLICATE, UNMAPPED }

    /** Dados da assinatura contidos no evento. */
    public record SubscriptionSnapshot(
            String subscriptionId,
            String customerId,
            String status,
            Instant currentPeriodEnd,
            boolean cancelAtPeriodEnd,
            String establishmentIdMetadata
    ) {}

    @Transactional
    public Outcome apply(String eventId, String eventType, Instant eventCreatedAt, SubscriptionSnapshot snapshot) {
        if (eventRepository.existsById(eventId)) {
            return Outcome.DUPLICATE;
        }

        Optional<EstablishmentSubscription> existing =
                subscriptionRepository.lockByStripeSubscriptionId(snapshot.subscriptionId());

        Outcome outcome;
        if (existing.isPresent()) {
            outcome = applyTo(existing.get(), eventCreatedAt, snapshot);
        } else {
            outcome = applyToNewOrReplaced(eventCreatedAt, snapshot);
        }

        record(eventId, eventType, eventCreatedAt, outcome);
        return outcome;
    }

    private Outcome applyToNewOrReplaced(Instant eventCreatedAt, SubscriptionSnapshot snapshot) {
        Optional<Establishment> establishment = establishmentFromMetadata(snapshot);
        if (establishment.isEmpty()) {
            LOGGER.warn("Assinatura Stripe {} sem estabelecimento associado; evento não aplicado.",
                    snapshot.subscriptionId());
            return Outcome.UNMAPPED;
        }

        Optional<EstablishmentSubscription> current =
                subscriptionRepository.lockByEstablishmentId(establishment.get().getId());

        if (current.isPresent()) {
            EstablishmentSubscription row = current.get();
            // Nova assinatura do mesmo estabelecimento (ex.: reassinatura): só
            // substitui a anterior se o evento for mais novo.
            if (eventCreatedAt.isBefore(row.getStatusEventAt())) {
                return Outcome.IGNORED_OUT_OF_ORDER;
            }
            row.setStripeSubscriptionId(snapshot.subscriptionId());
            row.setPastDueSince(null);
            row.setLastNonPastDueAt(null);
            row.setStripeStatus("replaced");
            return applyTo(row, eventCreatedAt, snapshot);
        }

        EstablishmentSubscription row = new EstablishmentSubscription();
        row.setEstablishment(establishment.get());
        row.setStripeSubscriptionId(snapshot.subscriptionId());
        row.setStripeStatus("new");
        row.setStatusEventAt(eventCreatedAt);
        return applyTo(row, eventCreatedAt, snapshot);
    }

    private Outcome applyTo(EstablishmentSubscription row, Instant eventAt, SubscriptionSnapshot snapshot) {
        boolean eventPastDue = PAST_DUE.equals(snapshot.status());
        boolean rowPastDue = PAST_DUE.equals(row.getStripeStatus());
        Outcome outcome;

        if (!eventAt.isBefore(row.getStatusEventAt())) {
            // Evento atual ou mais novo: define o status.
            if (eventPastDue) {
                if (!rowPastDue) {
                    row.setPastDueSince(eventAt);
                }
            } else {
                row.setPastDueSince(null);
                row.setLastNonPastDueAt(max(row.getLastNonPastDueAt(), eventAt));
            }
            row.setStripeStatus(snapshot.status());
            row.setStatusEventAt(eventAt);
            row.setStripeCustomerId(snapshot.customerId());
            row.setCurrentPeriodEnd(snapshot.currentPeriodEnd());
            row.setCancelAtPeriodEnd(snapshot.cancelAtPeriodEnd());
            outcome = Outcome.APPLIED;
        } else if (eventPastDue) {
            // past_due atrasado: pode antecipar o início da inadimplência atual.
            boolean afterLastRegular = row.getLastNonPastDueAt() == null
                    || eventAt.isAfter(row.getLastNonPastDueAt());
            boolean earlierStart = row.getPastDueSince() == null || eventAt.isBefore(row.getPastDueSince());

            if (rowPastDue && afterLastRegular && earlierStart) {
                row.setPastDueSince(eventAt);
                outcome = Outcome.ADJUSTED;
            } else {
                outcome = Outcome.IGNORED_OUT_OF_ORDER;
            }
        } else {
            // Evento regular atrasado: a assinatura estava em dia neste instante.
            row.setLastNonPastDueAt(max(row.getLastNonPastDueAt(), eventAt));

            if (rowPastDue && row.getPastDueSince() != null && !row.getPastDueSince().isAfter(eventAt)) {
                // A inadimplência atual começou depois deste evento: usa o
                // início conhecido mais seguro.
                row.setPastDueSince(row.getStatusEventAt());
                outcome = Outcome.ADJUSTED;
            } else {
                outcome = Outcome.IGNORED_OUT_OF_ORDER;
            }
        }

        row.setUpdatedAt(Instant.now(clock));
        subscriptionRepository.save(row);
        return outcome;
    }

    private Optional<Establishment> establishmentFromMetadata(SubscriptionSnapshot snapshot) {
        String value = snapshot.establishmentIdMetadata();
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return establishmentRepository.findById(UUID.fromString(value.trim()));
        } catch (IllegalArgumentException e) {
            LOGGER.warn("Metadata establishmentId inválido na assinatura {}.", snapshot.subscriptionId());
            return Optional.empty();
        }
    }

    private void record(String eventId, String type, Instant createdAt, Outcome outcome) {
        StripeEventRecord record = new StripeEventRecord();
        record.setEventId(eventId);
        record.setType(type);
        record.setEventCreatedAt(createdAt);
        record.setReceivedAt(Instant.now(clock));
        record.setOutcome(outcome.name());
        eventRepository.save(record);
    }

    private static Instant max(Instant a, Instant b) {
        if (a == null) {
            return b;
        }
        return a.isAfter(b) ? a : b;
    }
}
