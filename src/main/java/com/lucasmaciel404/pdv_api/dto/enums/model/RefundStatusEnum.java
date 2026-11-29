package com.lucasmaciel404.pdv_api.dto.enums.model;

/**
 * Estorno de pagamento (V13). Fluxo manual: nenhum provedor confirma o
 * estorno automaticamente.
 *
 * PENDING: solicitado pelo OWNER; o valor ainda NÃO foi devolvido, mas fica
 *          reservado (não pode ser estornado de novo).
 * CONFIRMED: o OWNER confirmou que o valor foi devolvido; único estado que
 *            conta como dinheiro devolvido.
 * FAILED: o estorno não foi realizado (ex.: recusado pelo provedor); libera a reserva.
 * CANCELED: o OWNER desistiu da solicitação; libera a reserva.
 */
public enum RefundStatusEnum {
    PENDING, CONFIRMED, FAILED, CANCELED
}
