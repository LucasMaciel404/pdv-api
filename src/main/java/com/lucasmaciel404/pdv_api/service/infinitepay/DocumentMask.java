package com.lucasmaciel404.pdv_api.service.infinitepay;

/** Normalização e máscara de CPF/CNPJ. */
public final class DocumentMask {

    private DocumentMask() {
    }

    public static String digits(String value) {
        return value == null ? null : value.replaceAll("[^0-9]", "");
    }

    /** Mantém só os 4 últimos dígitos, por exemplo "**********0144". */
    public static String mask(String digits) {
        if (digits == null || digits.isEmpty()) {
            return null;
        }
        int visible = Math.min(4, digits.length());
        return "*".repeat(digits.length() - visible) + digits.substring(digits.length() - visible);
    }
}
