package com.lucasmaciel404.pdv_api.service.subscription;

/** Consulta o estado real de uma assinatura na Stripe. */
public interface StripeSubscriptionGateway {

    enum Status { FOUND, NOT_FOUND, FAILED }

    record Result(Status status, StripeSubscriptionSyncService.SubscriptionSnapshot snapshot) {
        public static Result failed() {
            return new Result(Status.FAILED, null);
        }
    }

    Result retrieve(String subscriptionId);
}
