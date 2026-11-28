package com.lucasmaciel404.pdv_api.dto.request;

import jakarta.validation.constraints.Size;

/** Dados devolvidos pelo app InfinitePay: apenas informativos, nunca confirmação. */
public record TapDeviceReportRequest(
        @Size(max = 100) String transactionNsu,
        @Size(max = 100) String authorizationCode
) {
}
