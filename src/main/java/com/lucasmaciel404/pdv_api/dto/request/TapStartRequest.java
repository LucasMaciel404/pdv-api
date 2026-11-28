package com.lucasmaciel404.pdv_api.dto.request;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.UUID;

/** @param amount ausente = todo o saldo disponível */
public record TapStartRequest(
        @Positive @Digits(integer = 10, fraction = 2) BigDecimal amount,
        UUID clientRequestId
) {
}
