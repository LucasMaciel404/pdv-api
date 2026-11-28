package com.lucasmaciel404.pdv_api.dto.mapper;

import com.lucasmaciel404.pdv_api.dto.response.CardResponse;
import com.lucasmaciel404.pdv_api.model.CardModel;

/** Cartão para DTO. Lê só o id do estabelecimento (não inicializa o proxy LAZY). */
public final class CardMapper {

    private CardMapper() {
    }

    public static CardResponse toResponse(CardModel card) {
        return new CardResponse(
                card.getId(),
                card.getCardCode(),
                card.getActive(),
                card.getCreatedAt(),
                card.getEstablishment() != null ? card.getEstablishment().getId() : null
        );
    }
}
