package com.lucasmaciel404.pdv_api.service.subscription;

import com.lucasmaciel404.pdv_api.exception.ApiException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StripePlanCatalogTest {

    private final StripePlanCatalog catalog =
            new StripePlanCatalog(" MONTHLY:price_month , yearly:price_year, invalido, :sem_codigo ");

    @Test
    void planCodeResolvesThePriceConfiguredInTheBackend() {
        assertThat(catalog.resolvePriceId("MONTHLY", null)).isEqualTo("price_month");
        assertThat(catalog.resolvePriceId("yearly", null)).isEqualTo("price_year");
        // O código prevalece sobre um priceId enviado junto.
        assertThat(catalog.resolvePriceId("MONTHLY", "price_hacker")).isEqualTo("price_month");
    }

    @Test
    void legacyPriceIdIsAcceptedOnlyWhenAllowed() {
        assertThat(catalog.resolvePriceId(null, "price_year")).isEqualTo("price_year");

        assertNotAllowed(null, "price_not_configured");
        assertNotAllowed("ENTERPRISE", null);
        assertNotAllowed(null, null);
        assertNotAllowed(" ", " ");
    }

    @Test
    void malformedEntriesAreIgnored() {
        assertThat(catalog.plans()).containsOnlyKeys("MONTHLY", "YEARLY");
    }

    @Test
    void withoutConfigurationNoPlanIsAccepted() {
        StripePlanCatalog empty = new StripePlanCatalog("");

        assertThatThrownBy(() -> empty.resolvePriceId("MONTHLY", "price_month"))
                .isInstanceOf(ApiException.class);
    }

    private void assertNotAllowed(String plan, String priceId) {
        assertThatThrownBy(() -> catalog.resolvePriceId(plan, priceId))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getCode())
                        .isEqualTo(StripePlanCatalog.CODE_PLAN_NOT_ALLOWED));
    }
}
