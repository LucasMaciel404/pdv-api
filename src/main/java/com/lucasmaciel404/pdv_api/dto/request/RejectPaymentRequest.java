package com.lucasmaciel404.pdv_api.dto.request;

import jakarta.validation.constraints.Size;

public record RejectPaymentRequest(@Size(max = 255) String reason) {
}
