package com.lucasmaciel404.pdv_api.service.subscription;

import java.util.Map;

/** Criação da sessão de checkout de assinatura na Stripe. */
public interface StripeCheckoutGateway {

    /**
     * @param metadata gravado na sessão e na assinatura (subscription_data),
     *                 para que os eventos customer.subscription.* tragam o
     *                 estabelecimento e o dono
     * @return URL do checkout
     */
    String createSubscriptionCheckout(String customerId, String priceId, Map<String, String> metadata);
}
