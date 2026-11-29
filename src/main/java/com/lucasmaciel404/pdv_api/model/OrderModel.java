
package com.lucasmaciel404.pdv_api.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "orders")
public class OrderModel {

    @Id
    @GeneratedValue
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "table_id", nullable = false)
    private TableModel table;

    /**
     * Cartão NFC da comanda (V2). Nulo em pedidos anteriores à V2 que já
     * estavam encerrados. A FK composta (cartão + estabelecimento) e os
     * índices de unicidade são gerenciados pela migração, não pelo Hibernate.
     * Fora do JSON para manter o contrato legado de POST /order/items.
     */
    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "card_id", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private CardModel card;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderStatusEnum status;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "closed_at")
    private LocalDateTime closedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "establishment_id", nullable = false)
    private Establishment establishment;

    @Column(name = "subtotal_amount", precision = 12, scale = 2)
    private BigDecimal subtotalAmount;

    @Column(
            name = "service_fee_percentage",
            precision = 5,
            scale = 2
    )
    private BigDecimal serviceFeePercentage;

    @Column(name = "service_fee_amount", precision = 12, scale = 2)
    private BigDecimal serviceFeeAmount;

    @Column(name = "total_amount", precision = 12, scale = 2)
    private BigDecimal totalAmount;

    /** Percentual da taxa congelado no primeiro pagamento (ver V5). */
    @JsonIgnore
    @Column(name = "service_fee_percentage_frozen", nullable = false)
    private boolean serviceFeePercentageFrozen = false;

    /** Dispensa da taxa de serviço (somente OWNER). */
    @Column(name = "service_fee_waived", nullable = false)
    private boolean serviceFeeWaived = false;

    // Não serializado: esta entidade ainda é devolvida pela rota legada de itens.
    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "service_fee_waived_by")
    private UserModel serviceFeeWaivedBy;

    @JsonIgnore
    @Column(name = "service_fee_waived_at")
    private java.time.Instant serviceFeeWaivedAt;

    /** Cancelamento (V12): quando, por quem e o motivo opcional. */
    @JsonIgnore
    @Column(name = "canceled_at")
    private java.time.Instant canceledAt;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "canceled_by")
    private UserModel canceledBy;

    @JsonIgnore
    @Column(name = "cancel_reason", length = 255)
    private String cancelReason;

    @PrePersist
    private void prePersist() {
        if (status == null) {
            status = OrderStatusEnum.OPEN;
        }

        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }

        if (subtotalAmount == null) {
            subtotalAmount = BigDecimal.ZERO;
        }

        if (serviceFeePercentage == null) {
            serviceFeePercentage = BigDecimal.ZERO;
        }

        if (serviceFeeAmount == null) {
            serviceFeeAmount = BigDecimal.ZERO;
        }

        if (totalAmount == null) {
            totalAmount = BigDecimal.ZERO;
        }
    }
}
