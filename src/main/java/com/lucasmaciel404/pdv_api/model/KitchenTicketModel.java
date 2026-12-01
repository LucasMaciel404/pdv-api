package com.lucasmaciel404.pdv_api.model;

import com.lucasmaciel404.pdv_api.dto.enums.model.KitchenTicketStatusEnum;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Ticket de produção (V15): um envio de itens à cozinha. Guarda um snapshot
 * do que a cozinha exibe (mesa, cartão, quem enviou, produtos), independente
 * de alterações posteriores no cadastro e de qualquer meio de exibição ou
 * impressão.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "kitchen_tickets")
public class KitchenTicketModel {

    @Id
    @GeneratedValue
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "kitchen_id", nullable = false, updatable = false)
    private KitchenModel kitchen;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "establishment_id", nullable = false, updatable = false)
    private Establishment establishment;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, updatable = false)
    private OrderModel order;

    @Column(name = "ticket_number", nullable = false, updatable = false)
    private long ticketNumber;

    @Column(name = "table_number", updatable = false)
    private Integer tableNumber;

    @Column(name = "card_code", updatable = false)
    private String cardCode;

    /** Usuário autenticado que enviou os itens (nunca informado pelo cliente). */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sent_by", nullable = false, updatable = false)
    private UserModel sentBy;

    @Column(name = "sent_by_name", nullable = false, length = 100, updatable = false)
    private String sentByName;

    @Column(name = "sent_at", nullable = false, updatable = false)
    private Instant sentAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private KitchenTicketStatusEnum status;

    @Column(name = "status_changed_at", nullable = false)
    private Instant statusChangedAt;

    @Column(name = "preparation_started_at")
    private Instant preparationStartedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "preparation_started_by")
    private UserModel preparationStartedBy;

    @Column(name = "ready_at")
    private Instant readyAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ready_by")
    private UserModel readyBy;

    @Column(name = "canceled_at")
    private Instant canceledAt;

    @OneToMany(mappedBy = "ticket", cascade = CascadeType.PERSIST)
    @OrderBy("position ASC")
    private List<KitchenTicketItemModel> items = new ArrayList<>();
}
