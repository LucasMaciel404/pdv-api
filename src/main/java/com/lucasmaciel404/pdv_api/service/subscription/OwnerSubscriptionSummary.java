package com.lucasmaciel404.pdv_api.service.subscription;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

/**
 * Resumo para o campo legado {@code user.subscriptionActive} da resposta de
 * login: verdadeiro quando o usuário tem assinatura operacional em algum
 * estabelecimento em que é OWNER, ou uma assinatura pendente operacional.
 * Calculado a partir das assinaturas dos estabelecimentos, nunca da coluna
 * antiga de users.
 */
@Service
@RequiredArgsConstructor
public class OwnerSubscriptionSummary {

    private final EstablishmentSubscriptionRepository subscriptionRepository;
    private final UserEstablishmentRepository userEstablishmentRepository;
    private final Clock clock;

    @Transactional(readOnly = true)
    public boolean hasOperationalSubscription(UserModel user) {
        Instant now = Instant.now(clock);

        boolean pending = subscriptionRepository.findByOwnerUser_IdAndEstablishmentIsNull(user.getId()).stream()
                .anyMatch(s -> SubscriptionPolicy.evaluate(s, now).operational());
        if (pending) {
            return true;
        }

        return userEstablishmentRepository.findAllByUser_Id(user.getId()).stream()
                .filter(link -> link.getRole() == UserRoleEnum.OWNER)
                .anyMatch(link -> SubscriptionPolicy.evaluate(
                        subscriptionRepository.findByEstablishment_Id(link.getEstablishment().getId()).orElse(null),
                        now
                ).operational());
    }
}
