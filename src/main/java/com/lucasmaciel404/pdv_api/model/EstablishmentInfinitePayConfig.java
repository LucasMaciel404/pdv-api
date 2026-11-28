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

/** Conta InfinitePay de um estabelecimento (V8). No máximo uma ativa por estabelecimento. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "establishment_infinitepay_configs")
public class EstablishmentInfinitePayConfig {

    @Id
    @GeneratedValue
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "establishment_id", nullable = false)
    private Establishment establishment;

    @Column(nullable = false, length = 100)
    private String handle;

    /** CPF ou CNPJ (só dígitos) criptografado com DocumentCipher (V9). Nunca registrar em log nem devolver completo na consulta comum. */
    @Column(name = "doc_number", nullable = false, length = 255)
    private String docNumber;

    @Column(nullable = false)
    private boolean active = true;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "updated_by", nullable = false)
    private UserModel updatedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Override
    public String toString() {
        // Sem handle nem documento: evita vazamento em logs.
        return "EstablishmentInfinitePayConfig[id=" + id + ", active=" + active + "]";
    }
}
