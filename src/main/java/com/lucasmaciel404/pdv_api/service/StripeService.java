package com.lucasmaciel404.pdv_api.service;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.subscription.StripeCheckoutGateway;
import com.lucasmaciel404.pdv_api.service.subscription.StripePlanCatalog;
import com.lucasmaciel404.pdv_api.service.subscription.StripeSubscriptionSyncService;
import com.lucasmaciel404.pdv_api.service.subscription.SubscriptionPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class StripeService {

    public static final String CODE_SUBSCRIPTION_ALREADY_ACTIVE = "SUBSCRIPTION_ALREADY_ACTIVE";
    public static final String CODE_STRIPE_CUSTOMER_MISSING = "STRIPE_CUSTOMER_MISSING";

    private final UserRepository userRepository;
    private final UserEstablishmentRepository userEstablishmentRepository;
    private final EstablishmentSubscriptionRepository subscriptionRepository;
    private final AccessService accessService;
    private final StripeCheckoutGateway checkoutGateway;
    private final StripePlanCatalog planCatalog;
    private final Clock clock;

    /**
     * Cria o checkout da assinatura do estabelecimento.
     *
     * <ul>
     *   <li>Com {@code establishmentId}: exige OWNER daquele estabelecimento.</li>
     *   <li>Sem ele: usa o único estabelecimento OWNER do usuário; com vários,
     *   400 ESTABLISHMENT_CONTEXT_REQUIRED; sem nenhum, a assinatura nasce
     *   pendente e é associada ao primeiro estabelecimento criado.</li>
     *   <li>Estabelecimento (ou dono, se pendente) que já tem assinatura
     *   operacional: 409 SUBSCRIPTION_ALREADY_ACTIVE.</li>
     * </ul>
     *
     * O metadata da sessão e da assinatura leva establishmentId e userId,
     * usados pelo webhook para associar a assinatura.
     */
    public String createCheckoutSession(String email, String plan, String requestedPriceId, UUID establishmentId) {
        UserModel user = accessService.requireAuthenticatedUser(email);

        // O priceId vem sempre da lista permitida do Backend.
        String priceId = planCatalog.resolvePriceId(plan, requestedPriceId);

        UUID target = establishmentId != null
                ? accessService.requireOwner(email, establishmentId).getEstablishment().getId()
                : singleOwnedEstablishment(user);

        if (target != null) {
            if (accessService.subscriptionState(target).operational()) {
                throw alreadyActive();
            }
        } else if (hasOperationalPending(user)) {
            // Somente a assinatura (pendente) conta; o indicador antigo do usuário não.
            throw alreadyActive();
        }

        String customerId = user.getStripeCustomerId();
        if (customerId == null || customerId.isBlank()) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_STRIPE_CUSTOMER_MISSING,
                    "Usuário sem cadastro de cliente na Stripe.");
        }

        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put(StripeSubscriptionSyncService.METADATA_USER_ID, user.getId().toString());
        if (target != null) {
            metadata.put(StripeSubscriptionSyncService.METADATA_ESTABLISHMENT_ID, target.toString());
        }

        return checkoutGateway.createSubscriptionCheckout(customerId, priceId, metadata);
    }

    private UUID singleOwnedEstablishment(UserModel user) {
        List<UserEstablishment> owned = userEstablishmentRepository.findAllByUser_Id(user.getId()).stream()
                .filter(link -> link.getRole() == UserRoleEnum.OWNER)
                .toList();

        if (owned.size() > 1) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    EstablishmentContextResolver.CODE_CONTEXT_REQUIRED,
                    "Informe o estabelecimento (establishmentId) da assinatura."
            );
        }

        return owned.isEmpty() ? null : owned.getFirst().getEstablishment().getId();
    }

    private boolean hasOperationalPending(UserModel user) {
        Instant now = Instant.now(clock);
        return subscriptionRepository.findByOwnerUser_IdAndEstablishmentIsNull(user.getId()).stream()
                .anyMatch(s -> SubscriptionPolicy.evaluate(s, now).operational());
    }

    private static ApiException alreadyActive() {
        return new ApiException(HttpStatus.CONFLICT, CODE_SUBSCRIPTION_ALREADY_ACTIVE,
                "Já existe uma assinatura ativa para este estabelecimento.");
    }

    public String createPortalSession(String email) {

        UserModel user = accessService.requireAuthenticatedUser(email);

        String customerId = user.getStripeCustomerId();

        if (customerId == null || customerId.isBlank()) {
            throw new ApiException(HttpStatus.CONFLICT, CODE_STRIPE_CUSTOMER_MISSING,
                    "Usuário sem cadastro de cliente na Stripe.");
        }

        try {
            Map<String, Object> params = new HashMap<>();
            params.put("customer", customerId);
            params.put("return_url", "cardorder://(tabs)");

            com.stripe.model.billingportal.Session session =
                    com.stripe.model.billingportal.Session.create(params);

            return session.getUrl();

        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "STRIPE_UNAVAILABLE",
                    "Não foi possível abrir o portal de assinatura agora. Tente novamente.");
        }
    }
}
