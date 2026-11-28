package com.lucasmaciel404.pdv_api.dto.request;

import jakarta.validation.constraints.NotNull;

/** Dispensa (true) ou restaura (false) a taxa de serviço. Somente OWNER. */
public record ServiceFeeWaiverRequest(@NotNull Boolean waived) {
}
