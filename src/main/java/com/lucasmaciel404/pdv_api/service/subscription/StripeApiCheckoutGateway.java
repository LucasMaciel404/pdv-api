package com.lucasmaciel404.pdv_api.service.subscription;

import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.stripe.exception.StripeException;
import com.stripe.model.checkout.Session;
import com.stripe.param.checkout.SessionCreateParams;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Implementação real com a API da Stripe. */
@Component
public class StripeApiCheckoutGateway implements StripeCheckoutGateway {

    @Override
    public String createSubscriptionCheckout(String customerId, String priceId, Map<String, String> metadata) {
        SessionCreateParams params = SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.SUBSCRIPTION)
                .setCustomer(customerId)
                .putAllMetadata(metadata)
                .setSubscriptionData(
                        SessionCreateParams.SubscriptionData.builder()
                                .putAllMetadata(metadata)
                                .build()
                )
                .addLineItem(
                        SessionCreateParams.LineItem.builder()
                                .setPrice(priceId)
                                .setQuantity(1L)
                                .build()
                )
                .setSuccessUrl("cardorder://success")
                .setCancelUrl("cardorder://cancel")
                .build();

        try {
            return Session.create(params).getUrl();
        } catch (StripeException e) {
            throw new ApiException(
                    HttpStatus.BAD_GATEWAY,
                    "STRIPE_UNAVAILABLE",
                    "Não foi possível iniciar o checkout. Tente novamente."
            );
        }
    }
}
