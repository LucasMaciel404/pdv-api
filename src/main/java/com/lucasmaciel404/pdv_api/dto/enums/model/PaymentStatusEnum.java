package com.lucasmaciel404.pdv_api.dto.enums.model;

/**
 * PENDING: tentativa InfiniteTap iniciada pelo OWNER; reserva o valor.
 * DEVICE_REPORTED: o dispositivo informou retorno; continua só reservando.
 * CONFIRMED: conciliado (ou dinheiro); único estado que quita o saldo.
 * REJECTED: recusado na conciliação; libera a reserva.
 * CANCELED: tentativa cancelada pelo OWNER; libera a reserva.
 */
public enum PaymentStatusEnum {
    PENDING, DEVICE_REPORTED, CONFIRMED, REJECTED, CANCELED;

    /** Estados que reservam saldo sem quitá-lo. */
    public static final java.util.List<PaymentStatusEnum> RESERVING = java.util.List.of(PENDING, DEVICE_REPORTED);
}
