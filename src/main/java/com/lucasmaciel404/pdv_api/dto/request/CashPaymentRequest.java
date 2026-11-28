package com.lucasmaciel404.pdv_api.dto.request;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Pagamento em dinheiro (WAITER ou OWNER).
 *
 * @param amount          parte da comanda quitada; ausente = todo o saldo disponível
 * @param receivedAmount  valor entregue pelo cliente; o troco é calculado pelo servidor
 * @param clientRequestId opcional; repetir o mesmo id devolve o mesmo pagamento
 */
public record CashPaymentRequest(
        @Positive @Digits(integer = 10, fraction = 2) BigDecimal amount,
        @NotNull @Positive @Digits(integer = 10, fraction = 2) BigDecimal receivedAmount,
        UUID clientRequestId
) {
}
