package com.lucasmaciel404.pdv_api.service.crypto;

import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.EstablishmentInfinitePayConfig;
import com.lucasmaciel404.pdv_api.model.OrderPaymentModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentInfinitePayConfigRepository;
import com.lucasmaciel404.pdv_api.repository.OrderPaymentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DocumentCipherTest {

    private static final String KEY_V1 = key('1');
    private static final String KEY_V2 = key('2');
    private static final UUID EST_A = UUID.randomUUID();
    private static final UUID EST_B = UUID.randomUUID();

    private final DocumentCipher v1 = new DocumentCipher("v1:" + KEY_V1, "v1");

    @Test
    void roundTripUsesRandomIvAndNeverStoresPlaintext() {
        String first = v1.encrypt("27346981000144", EST_A);
        String second = v1.encrypt("27346981000144", EST_A);

        assertThat(first).startsWith("enc:v1:").doesNotContain("27346981000144").isNotEqualTo(second);
        assertThat(v1.decrypt(first, EST_A)).isEqualTo("27346981000144");
        assertThat(v1.decrypt(second, EST_A)).isEqualTo("27346981000144");
        assertThat(DocumentCipher.versionOf(first)).isEqualTo("v1");
        assertThat(v1.encrypt(null, EST_A)).isNull();
    }

    @Test
    void valueCopiedToAnotherEstablishmentOrTamperedDoesNotDecrypt() {
        String stored = v1.encrypt("12345678909", EST_A);

        assertUnavailable(() -> v1.decrypt(stored, EST_B));
        String tampered = stored.substring(0, stored.length() - 4) + (stored.endsWith("AAAA") ? "BBBB" : "AAAA");
        assertUnavailable(() -> v1.decrypt(tampered, EST_A));
        // Texto antigo nunca é devolvido como se fosse decriptado.
        assertUnavailable(() -> v1.decrypt("12345678909", EST_A));
        assertThat(v1.tryDecrypt(stored, EST_B)).isNull();
    }

    @Test
    void rotationDecryptsOldKeysAndEncryptsWithTheActiveOne() {
        String old = v1.encrypt("27346981000144", EST_A);
        DocumentCipher rotated = new DocumentCipher("v1:" + KEY_V1 + ",v2:" + KEY_V2, "v2");

        assertThat(rotated.decrypt(old, EST_A)).isEqualTo("27346981000144");
        assertThat(rotated.needsReencryption(old)).isTrue();
        String renewed = rotated.encrypt("27346981000144", EST_A);
        assertThat(renewed).startsWith("enc:v2:");
        assertThat(rotated.needsReencryption(renewed)).isFalse();

        // Sem a chave antiga, o valor antigo não é lido.
        DocumentCipher onlyV2 = new DocumentCipher("v2:" + KEY_V2, "v2");
        assertUnavailable(() -> onlyV2.decrypt(old, EST_A));
    }

    @Test
    void missingConfigurationFailsSafelyAndMalformedConfigurationFailsAtStartup() {
        DocumentCipher none = new DocumentCipher("", "");
        assertThat(none.available()).isFalse();
        assertUnavailable(() -> none.encrypt("12345678909", EST_A));
        assertUnavailable(() -> none.decrypt("enc:v1:abc", EST_A));
        assertThat(none.tryDecrypt("enc:v1:abc", EST_A)).isNull();

        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        for (String[] bad : new String[][]{
                {"v1:" + shortKey, "v1"},
                {"v1:not-base64!!", "v1"},
                {"v1:" + KEY_V1, "v9"},
                {"v1:" + KEY_V1, ""},
                {"sem-separador", "v1"}}) {
            assertThatThrownBy(() -> new DocumentCipher(bad[0], bad[1]))
                    .isInstanceOf(IllegalStateException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain(KEY_V1).doesNotContain(shortKey));
        }
    }

    @Test
    void maintenanceMigratesPlaintextAndRotatesKeysIdempotently() {
        Establishment establishment = new Establishment();
        establishment.setId(EST_A);

        EstablishmentInfinitePayConfig legacyConfig = new EstablishmentInfinitePayConfig();
        legacyConfig.setEstablishment(establishment);
        legacyConfig.setDocNumber("27346981000144");

        OrderPaymentModel payment = new OrderPaymentModel();
        payment.setEstablishment(establishment);
        payment.setSentDocNumber(v1.encrypt("27346981000144", EST_A));
        payment.setMerchantDocument("27.346.981/0001-44");

        OrderPaymentModel cash = new OrderPaymentModel();
        cash.setEstablishment(establishment);

        var configs = mock(EstablishmentInfinitePayConfigRepository.class);
        var payments = mock(OrderPaymentRepository.class);
        var incidents = mock(com.lucasmaciel404.pdv_api.repository.OrderPaymentDeviceIncidentRepository.class);
        var incident = new com.lucasmaciel404.pdv_api.model.OrderPaymentDeviceIncidentModel();
        incident.setEstablishment(establishment);
        incident.setMerchantDocument(v1.encrypt("11.111.111/0001-11", EST_A));
        when(incidents.findAll()).thenReturn(List.of(incident));
        when(configs.findAll()).thenReturn(List.of(legacyConfig));
        when(payments.findAll()).thenReturn(List.of(payment, cash));

        DocumentCipher rotated = new DocumentCipher("v1:" + KEY_V1 + ",v2:" + KEY_V2, "v2");
        var maintenance = new DocumentEncryptionMaintenance(rotated, configs, payments, incidents);

        assertThat(maintenance.reencryptAll()).isEqualTo(4);
        assertThat(incident.getMerchantDocument()).startsWith("enc:v2:");
        assertThat(rotated.decrypt(incident.getMerchantDocument(), EST_A)).isEqualTo("11.111.111/0001-11");
        assertThat(legacyConfig.getDocNumber()).startsWith("enc:v2:");
        assertThat(payment.getSentDocNumber()).startsWith("enc:v2:");
        assertThat(payment.getMerchantDocument()).startsWith("enc:v2:");
        assertThat(rotated.decrypt(legacyConfig.getDocNumber(), EST_A)).isEqualTo("27346981000144");
        assertThat(rotated.decrypt(payment.getMerchantDocument(), EST_A)).isEqualTo("27.346.981/0001-44");
        assertThat(cash.getSentDocNumber()).isNull();

        assertThat(maintenance.reencryptAll()).isZero();

        var withoutKey = new DocumentEncryptionMaintenance(new DocumentCipher("", ""), configs, payments, incidents);
        assertThatThrownBy(withoutKey::reencryptAll).isInstanceOf(IllegalStateException.class);
    }

    private static void assertUnavailable(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(((ApiException) e).getCode()).isEqualTo(DocumentCipher.CODE_UNAVAILABLE);
                });
    }

    private static String key(char fill) {
        return Base64.getEncoder().encodeToString(String.valueOf(fill).repeat(32).getBytes());
    }
}
