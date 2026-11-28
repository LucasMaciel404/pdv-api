package com.lucasmaciel404.pdv_api.service.subscription;

import com.stripe.exception.InvalidRequestException;
import com.stripe.exception.StripeException;
import com.stripe.model.Subscription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Implementação real: Subscription.retrieve na API da Stripe. */
@Component
public class StripeApiSubscriptionGateway implements StripeSubscriptionGateway {

    private static final Logger LOGGER = LoggerFactory.getLogger(StripeApiSubscriptionGateway.class);

    @Override
    public Result retrieve(String subscriptionId) {
        try {
            Subscription subscription = Subscription.retrieve(subscriptionId);
            return new Result(Status.FOUND, StripeSubscriptionMapper.snapshotOf(subscription));
        } catch (InvalidRequestException e) {
            if ("resource_missing".equals(e.getCode())) {
                return new Result(Status.NOT_FOUND, null);
            }
            LOGGER.warn("Falha ao consultar a assinatura {} na Stripe: {}", subscriptionId, e.getMessage());
            return Result.failed();
        } catch (StripeException | RuntimeException e) {
            LOGGER.warn("Falha ao consultar a assinatura {} na Stripe: {}", subscriptionId, e.getMessage());
            return Result.failed();
        }
    }
}
