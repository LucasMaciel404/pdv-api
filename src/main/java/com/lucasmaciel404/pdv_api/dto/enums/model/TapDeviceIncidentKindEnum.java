package com.lucasmaciel404.pdv_api.dto.enums.model;

/** Retorno do InfiniteTap que não altera o pagamento (V10). */
public enum TapDeviceIncidentKindEnum {
    /** Recebido depois de CANCELED ou REJECTED. */
    LATE,
    /** NSU diferente do já registrado (DEVICE_REPORTED ou CONFIRMED). */
    DIVERGENT
}
