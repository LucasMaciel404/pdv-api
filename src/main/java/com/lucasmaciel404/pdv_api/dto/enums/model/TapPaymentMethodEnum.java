package com.lucasmaciel404.pdv_api.dto.enums.model;

/** Modalidade do cartão no InfiniteTap (parâmetro payment_method: credit/debit). */
public enum TapPaymentMethodEnum {
    CREDIT, DEBIT;

    /** Valor esperado pelo Deep Link do InfinitePay. */
    public String deepLinkValue() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
