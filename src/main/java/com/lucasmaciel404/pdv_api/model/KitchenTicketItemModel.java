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

import java.util.UUID;

/** Produto de um ticket da cozinha (snapshot do nome no envio). */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "kitchen_ticket_items")
public class KitchenTicketItemModel {

    @Id
    @GeneratedValue
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ticket_id", nullable = false, updatable = false)
    private KitchenTicketModel ticket;

    @Column(nullable = false, updatable = false)
    private int position;

    /** Referência ao produto; o que a cozinha exibe é o snapshot abaixo. */
    @Column(name = "product_id", updatable = false)
    private UUID productId;

    @Column(name = "product_name", nullable = false, updatable = false)
    private String productName;

    @Column(nullable = false, updatable = false)
    private int quantity;

    @Column(length = 255, updatable = false)
    private String notes;
}
