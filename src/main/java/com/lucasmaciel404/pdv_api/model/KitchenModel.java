package com.lucasmaciel404.pdv_api.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * Cozinha do estabelecimento (V15). No máximo uma por estabelecimento
 * ({@code uk_kitchens_establishment}).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "kitchens")
public class KitchenModel {

    @Id
    @GeneratedValue
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "establishment_id", nullable = false, updatable = false)
    private Establishment establishment;

    @Column(nullable = false, length = 100)
    private String name;

    /** Próximo número da fila; só alterado com a linha travada. */
    @Column(name = "next_ticket_number", nullable = false)
    private long nextTicketNumber = 1;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
    private UserModel createdBy;
}
