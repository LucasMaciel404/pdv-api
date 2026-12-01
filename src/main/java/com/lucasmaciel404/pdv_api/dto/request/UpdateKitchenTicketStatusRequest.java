package com.lucasmaciel404.pdv_api.dto.request;

import com.lucasmaciel404.pdv_api.dto.enums.model.KitchenTicketStatusEnum;
import jakarta.validation.constraints.NotNull;

/** Novo estado de produção: IN_PREPARATION ou READY. */
public record UpdateKitchenTicketStatusRequest(
        @NotNull(message = "Informe o novo estado.")
        KitchenTicketStatusEnum status
) {
}
