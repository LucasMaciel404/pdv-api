package com.lucasmaciel404.pdv_api.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** Evento da Stripe já processado (idempotência do webhook). */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "stripe_events")
public class StripeEventRecord {

    @Id
    @Column(name = "event_id")
    private String eventId;

    @Column(nullable = false, length = 100)
    private String type;

    @Column(name = "event_created_at", nullable = false)
    private Instant eventCreatedAt;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Column(nullable = false, length = 30)
    private String outcome;
}
