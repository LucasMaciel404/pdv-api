package com.lucasmaciel404.pdv_api.service.subscription;

import com.lucasmaciel404.pdv_api.exception.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Planos permitidos, configurados no Backend pela variável de ambiente
 * {@code STRIPE_PLANS} (propriedade {@code stripe.plans}) no formato
 * {@code CODIGO:price_id,CODIGO2:price_id2}, por exemplo
 * {@code MONTHLY:price_123,YEARLY:price_456}.
 *
 * O Mobile envia o código do plano; o priceId nunca é escolhido pelo cliente.
 * Sem configuração, nenhum plano é aceito.
 */
@Component
public class StripePlanCatalog {

    public static final String CODE_PLAN_NOT_ALLOWED = "PLAN_NOT_ALLOWED";

    private final Map<String, String> pricesByPlan;

    public StripePlanCatalog(@Value("${stripe.plans:}") String configuration) {
        this.pricesByPlan = Collections.unmodifiableMap(parse(configuration));
    }

    /**
     * Resolve o priceId do checkout.
     *
     * @param plan    código do plano (contrato novo)
     * @param priceId priceId enviado pelo contrato antigo; aceito somente se
     *                estiver na lista permitida
     */
    public String resolvePriceId(String plan, String priceId) {
        if (plan != null && !plan.isBlank()) {
            String resolved = pricesByPlan.get(plan.trim().toUpperCase(Locale.ROOT));
            if (resolved == null) {
                throw notAllowed();
            }
            return resolved;
        }

        if (priceId != null && !priceId.isBlank() && pricesByPlan.containsValue(priceId.trim())) {
            return priceId.trim();
        }

        throw notAllowed();
    }

    public Map<String, String> plans() {
        return pricesByPlan;
    }

    private static ApiException notAllowed() {
        return new ApiException(HttpStatus.BAD_REQUEST, CODE_PLAN_NOT_ALLOWED,
                "Plano de assinatura não permitido.");
    }

    private static Map<String, String> parse(String configuration) {
        Map<String, String> plans = new LinkedHashMap<>();
        if (configuration == null || configuration.isBlank()) {
            return plans;
        }
        for (String entry : configuration.split(",")) {
            String[] parts = entry.trim().split(":", 2);
            if (parts.length == 2 && !parts[0].isBlank() && !parts[1].isBlank()) {
                plans.put(parts[0].trim().toUpperCase(Locale.ROOT), parts[1].trim());
            }
        }
        return plans;
    }
}
