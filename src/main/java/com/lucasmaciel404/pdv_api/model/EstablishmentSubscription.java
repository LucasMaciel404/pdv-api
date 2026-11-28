package com.lucasmaciel404.pdv_api.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * Assinatura Stripe de um estabelecimento (V3). Os instantes vêm dos eventos
 * da Stripe ou do relógio do servidor, nunca do dispositivo.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "establishment_subscriptions")
public class EstablishmentSubscription {

    @Id
    @GeneratedValue
    private UUID id;

    /** Nulo enquanto a assinatura está pendente de associação. */
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "establishment_id")
    private Establishment establishment;

    /** Dono que assinou; identifica a assinatura pendente de associação. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "owner_user_id")
    private UserModel ownerUser;

    @Column(name = "stripe_subscription_id", nullable = false)
    private String stripeSubscriptionId;

    @Column(name = "stripe_customer_id")
    private String stripeCustomerId;

    @Column(name = "stripe_status", nullable = false, length = 50)
    private String stripeStatus;

    @Column(name = "current_period_end")
    private Instant currentPeriodEnd;

    @Column(name = "cancel_at_period_end", nullable = false)
    private boolean cancelAtPeriodEnd;

    @Column(name = "past_due_since")
    private Instant pastDueSince;

    @Column(name = "status_event_at", nullable = false)
    private Instant statusEventAt;

    @Column(name = "last_non_past_due_at")
    private Instant lastNonPastDueAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
