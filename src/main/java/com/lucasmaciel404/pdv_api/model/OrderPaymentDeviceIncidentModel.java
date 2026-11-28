package com.lucasmaciel404.pdv_api.model;

import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.TapDeviceIncidentKindEnum;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
 * Retorno do InfiniteTap tardio ou divergente (V10), só de inserção. Guarda o
 * que o app devolveu sem alterar o pagamento; nunca confirma nem libera nada.
 * O documento fica criptografado (enc:v1:).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "order_payment_device_incidents")
public class OrderPaymentDeviceIncidentModel {

    @Id
    @GeneratedValue
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "establishment_id", nullable = false)
    private Establishment establishment;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private OrderModel order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", nullable = false)
    private OrderPaymentModel payment;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "audit_event_id", nullable = false)
    private OrderAuditEventModel auditEvent;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TapDeviceIncidentKindEnum kind;

    /** Estado do pagamento quando o retorno chegou (não muda depois). */
    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false, length = 20)
    private PaymentStatusEnum paymentStatus;

    @Column(name = "reported_order_id", length = 100)
    private String reportedOrderId;

    @Column(name = "transaction_nsu", length = 100)
    private String transactionNsu;

    @Column(name = "authorization_code", length = 100)
    private String authorizationCode;

    @Column(name = "card_brand", length = 40)
    private String cardBrand;

    @Column(name = "device_user_id", length = 100)
    private String deviceUserId;

    @Column(name = "device_access_id", length = 100)
    private String deviceAccessId;

    @Column(name = "merchant_handle", length = 100)
    private String merchantHandle;

    @Column(name = "merchant_document", length = 255)
    private String merchantDocument;

    @Column(name = "device_warning", length = 255)
    private String deviceWarning;

    @Column(nullable = false, length = 64)
    private String fingerprint;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reported_by", nullable = false)
    private UserModel reportedBy;

    @Column(name = "reported_at", nullable = false)
    private Instant reportedAt;
}
