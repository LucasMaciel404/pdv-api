package com.lucasmaciel404.pdv_api.service.crypto;

import com.lucasmaciel404.pdv_api.exception.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Criptografia de CPF/CNPJ (AES-256-GCM) feita na aplicação.
 *
 * <p>Chaves externas, nunca no código, no Git, nas migrations ou no banco:</p>
 * <ul>
 *   <li>{@code DOCUMENT_ENCRYPTION_KEYS}: {@code versao:chaveBase64} separados
 *       por vírgula. Cada chave tem 32 bytes (256 bits) em Base64.</li>
 *   <li>{@code DOCUMENT_ENCRYPTION_ACTIVE_KEY}: versão usada para criptografar.
 *       As demais só decriptam (rotação).</li>
 * </ul>
 *
 * <p>Formato gravado: {@code enc:<versao>:<base64(iv de 12 bytes + texto cifrado + tag)>}.
 * O AAD amarra o valor ao estabelecimento: copiado para outro estabelecimento,
 * ele não decripta.</p>
 *
 * <p>Falha segura: sem chaves configuradas, a aplicação sobe, mas qualquer
 * criptografia ou decriptação responde 503 {@code DOCUMENT_ENCRYPTION_UNAVAILABLE},
 * e nada é gravado em texto. Chaves malformadas impedem a inicialização. Nenhuma
 * mensagem inclui chave, documento ou texto decriptado.</p>
 */
@Component
public class DocumentCipher {

    public static final String PREFIX = "enc:";
    public static final String CODE_UNAVAILABLE = "DOCUMENT_ENCRYPTION_UNAVAILABLE";

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final Map<String, SecretKeySpec> keys;
    private final String activeVersion;
    private final SecureRandom random = new SecureRandom();

    public DocumentCipher(
            @Value("${documents.encryption.keys:}") String keysConfig,
            @Value("${documents.encryption.active-key:}") String activeVersion
    ) {
        this.keys = Collections.unmodifiableMap(parse(keysConfig));
        if (keys.isEmpty()) {
            this.activeVersion = null;
            return;
        }
        if (activeVersion == null || activeVersion.isBlank() || !keys.containsKey(activeVersion.trim())) {
            throw new IllegalStateException(
                    "DOCUMENT_ENCRYPTION_ACTIVE_KEY ausente ou sem chave correspondente em DOCUMENT_ENCRYPTION_KEYS.");
        }
        this.activeVersion = activeVersion.trim();
    }

    public boolean available() {
        return activeVersion != null;
    }

    public String activeVersion() {
        return activeVersion;
    }

    public static boolean isEncrypted(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    /** Versão da chave de um valor criptografado, ou null para texto. */
    public static String versionOf(String value) {
        if (!isEncrypted(value)) {
            return null;
        }
        int end = value.indexOf(':', PREFIX.length());
        return end < 0 ? null : value.substring(PREFIX.length(), end);
    }

    public String encrypt(String plaintext, UUID establishmentId) {
        if (plaintext == null) {
            return null;
        }
        requireAvailable();
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keys.get(activeVersion), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aad(establishmentId));
            byte[] sealed = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out = ByteBuffer.allocate(iv.length + sealed.length).put(iv).put(sealed).array();
            return PREFIX + activeVersion + ":" + Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw unavailable();
        }
    }

    public String decrypt(String stored, UUID establishmentId) {
        if (stored == null) {
            return null;
        }
        requireAvailable();
        String version = versionOf(stored);
        SecretKeySpec key = version != null ? keys.get(version) : null;
        if (key == null) {
            // Texto não migrado ou chave de versão desconhecida: nunca devolve o valor.
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, CODE_UNAVAILABLE,
                    "Documento não pode ser lido com as chaves configuradas.");
        }
        try {
            byte[] data = Base64.getDecoder().decode(stored.substring(PREFIX.length() + version.length() + 1));
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES));
            cipher.updateAAD(aad(establishmentId));
            return new String(cipher.doFinal(data, IV_BYTES, data.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, CODE_UNAVAILABLE,
                    "Documento não pode ser lido com as chaves configuradas.");
        }
    }

    /** Decripta sem lançar: null se indisponível ou inválido (telas de leitura, sem vazar nada). */
    public String tryDecrypt(String stored, UUID establishmentId) {
        if (stored == null || !available()) {
            return null;
        }
        try {
            return decrypt(stored, establishmentId);
        } catch (ApiException e) {
            return null;
        }
    }

    /** Precisa ser (re)criptografado: texto antigo ou chave diferente da ativa. */
    public boolean needsReencryption(String stored) {
        return stored != null && !activeVersion.equals(versionOf(stored));
    }

    private void requireAvailable() {
        if (!available()) {
            throw unavailable();
        }
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, CODE_UNAVAILABLE,
                "A criptografia de documentos não está configurada no servidor.");
    }

    private static byte[] aad(UUID establishmentId) {
        return ("cardorder-document:" + establishmentId).getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, SecretKeySpec> parse(String config) {
        Map<String, SecretKeySpec> parsed = new LinkedHashMap<>();
        if (config == null || config.isBlank()) {
            return parsed;
        }
        for (String entry : config.split(",")) {
            String[] parts = entry.trim().split(":", 2);
            if (parts.length != 2 || !parts[0].matches("[A-Za-z0-9_-]{1,20}")) {
                throw new IllegalStateException("DOCUMENT_ENCRYPTION_KEYS malformada (use versao:chaveBase64).");
            }
            byte[] key;
            try {
                key = Base64.getDecoder().decode(parts[1].trim());
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("DOCUMENT_ENCRYPTION_KEYS: chave " + parts[0] + " não é Base64.");
            }
            if (key.length != 32) {
                throw new IllegalStateException("DOCUMENT_ENCRYPTION_KEYS: chave " + parts[0] + " precisa de 32 bytes.");
            }
            parsed.put(parts[0], new SecretKeySpec(key, "AES"));
        }
        return parsed;
    }
}
