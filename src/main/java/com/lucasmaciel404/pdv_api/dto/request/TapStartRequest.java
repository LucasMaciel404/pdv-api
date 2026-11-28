package com.lucasmaciel404.pdv_api.dto.request;

import com.lucasmaciel404.pdv_api.dto.enums.model.TapPaymentMethodEnum;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Início da tentativa InfiniteTap. As regras da documentação (mínimo de
 * R$ 1,00, crédito de 1 a 12 parcelas com no mínimo R$ 1,00 cada, débito sem
 * parcelas) são validadas no serviço, depois de resolver o valor.
 *
 * @param amount        ausente = todo o saldo disponível
 * @param paymentMethod obrigatório: CREDIT ou DEBIT
 * @param installments  obrigatório no crédito; proibido no débito
 */
public record TapStartRequest(
        @Positive @Digits(integer = 10, fraction = 2) BigDecimal amount,
        TapPaymentMethodEnum paymentMethod,
        Integer installments,
        UUID clientRequestId
) {
}
