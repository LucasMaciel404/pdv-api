package com.lucasmaciel404.pdv_api.service;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.request.CardRequest;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.CardModel;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.repository.CardRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CardService {

    private final CardRepository cardRepository;
    private final EstablishmentRepository establishmentRepository;
    private final AccessService accessService;
    private final EstablishmentContextResolver contextResolver;
    private final OrderRepository orderRepository;

    /** Exige que o vínculo informado seja de OWNER, com a mensagem da operação. */
    private static UserEstablishment requireOwnerRole(
            UserEstablishment link,
            String message
    ) {
        if (link.getRole() != UserRoleEnum.OWNER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, message);
        }

        return link;
    }

    @Transactional
    public CardModel createCard(CardRequest request, String email) {
        Establishment establishment = establishmentRepository
                .findById(request.estabilishment())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Estabelecimento não encontrado"
                ));

        requireOwnerRole(
                accessService.requireMembership(email, establishment.getId()),
                "Somente o proprietário pode gerenciar cartões"
        );
        accessService.requireOperational(establishment.getId());

        Optional<CardModel> existingCard =
                cardRepository.findByCardCodeAndEstablishmentId(
                        request.cardId(),
                        establishment.getId()
                );

        if (existingCard.isPresent()) {
            CardModel card = existingCard.get();

            if (Boolean.TRUE.equals(card.getActive())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Este cartão já está cadastrado neste estabelecimento"
                );
            }

            card.setActive(true);
            return cardRepository.save(card);
        }

        CardModel newCard = new CardModel();
        newCard.setCardCode(request.cardId());
        newCard.setActive(true);
        newCard.setEstablishment(establishment);

        return cardRepository.save(newCard);
    }

    @Transactional
    public void deleteCard(UUID cardId, String email, String establishmentHeader) {
        UserEstablishment link = requireOwnerRole(
                contextResolver.resolve(email, establishmentHeader),
                "Somente o proprietário pode desativar cartões"
        );
        accessService.requireOperational(link.getEstablishment().getId());

        CardModel card = cardRepository
                .findByIdAndEstablishmentId(
                        cardId, link.getEstablishment().getId()
                )
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Cartão não encontrado"
                ));

        if (Boolean.FALSE.equals(card.getActive())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Este cartão já está desativado"
            );
        }

        // O cartão continua em uso enquanto a comanda dele estiver aberta.
        if (orderRepository.existsByCard_IdAndStatus(card.getId(), OrderStatusEnum.OPEN)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    OrderService.CODE_CARD_IN_USE,
                    "Cartão em uso em uma comanda aberta não pode ser desativado"
            );
        }

        card.setActive(false);
        cardRepository.save(card);
    }
    @Transactional(readOnly = true)
    public List<CardModel> getCardsByEstablishment(String email, String establishmentHeader) {
        UserEstablishment link = requireOwnerRole(
                contextResolver.resolve(email, establishmentHeader),
                "Somente o proprietário pode consultar cartões"
        );

        return cardRepository.findByEstablishmentId(
                link.getEstablishment().getId()
        );
    }
}