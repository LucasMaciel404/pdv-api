package com.lucasmaciel404.pdv_api.dto.enums.model;

/**
 * CONFIRMED: conta no saldo pago.
 * DEVICE_REPORTED: informado pelo dispositivo, aguardando conciliação do OWNER;
 * reserva o valor, mas não quita a comanda.
 * REJECTED: recusado na conciliação; não conta.
 */
public enum PaymentStatusEnum { CONFIRMED, DEVICE_REPORTED, REJECTED }
