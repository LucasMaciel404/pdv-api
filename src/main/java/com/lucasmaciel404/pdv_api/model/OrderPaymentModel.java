package com.lucasmaciel404.pdv_api.model;

import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentMethodEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentProviderEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.PaymentStatusEnum;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Pagamento (parcial ou total) de uma comanda. Ver V5__order_payments.sql. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "order_payments")
public class OrderPaymentModel {

    @Id
    @GeneratedValue
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private OrderModel order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "establishment_id", nullable = false)
    private Establishment establishment;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private PaymentMethodEnum method;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private PaymentProviderEnum provider;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private PaymentStatusEnum status;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "received_amount", precision = 12, scale = 2)
    private BigDecimal receivedAmount;

    @Column(name = "change_amount", precision = 12, scale = 2)
    private BigDecimal changeAmount;

    @Column(name = "transaction_nsu", length = 100)
    private String transactionNsu;

    @Column(name = "authorization_code", length = 100)
    private String authorizationCode;

    @Column(name = "client_request_id")
    private UUID clientRequestId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false)
    private UserModel createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "confirmed_by")
    private UserModel confirmedBy;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "rejected_by")
    private UserModel rejectedBy;

    @Column(name = "rejected_at")
    private Instant rejectedAt;

    @Column(name = "rejection_reason", length = 255)
    private String rejectionReason;

    @Column(name = "reported_at")
    private Instant reportedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "canceled_by")
    private UserModel canceledBy;

    @Column(name = "canceled_at")
    private Instant canceledAt;

    @Column(name = "cancel_reason", length = 255)
    private String cancelReason;

    // ---- InfiniteTap (V7) ----

    @Enumerated(EnumType.STRING)
    @Column(name = "tap_payment_method", length = 10)
    private com.lucasmaciel404.pdv_api.dto.enums.model.TapPaymentMethodEnum tapPaymentMethod;

    @Column(name = "installments")
    private Integer installments;

    @Column(name = "reported_order_id", length = 100)
    private String reportedOrderId;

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

    // ---- Conta enviada ao app no início da tentativa (V8, snapshot) ----

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "infinitepay_config_id")
    private EstablishmentInfinitePayConfig infinitePayConfig;

    @Column(name = "sent_handle", length = 100)
    private String sentHandle;

    @Column(name = "sent_doc_number", length = 255)
    private String sentDocNumber;
}
