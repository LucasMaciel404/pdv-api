package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.request.CardRequest;
import com.lucasmaciel404.pdv_api.dto.mapper.CardMapper;
import com.lucasmaciel404.pdv_api.dto.response.CardResponse;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.CardService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.List;
import java.util.UUID;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/card")
public class CardController {

    private final CardService cardService;

    @GetMapping
    public ResponseEntity<List<CardResponse>> getCards(
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false)
            String establishmentId
    ) {
        return ResponseEntity.ok(
                cardService.getCardsByEstablishment(
                        authentication.getName(),
                        establishmentId
                ).stream().map(CardMapper::toResponse).toList()
        );
    }

    @PostMapping
    public ResponseEntity<CardResponse> createCard(
            @RequestBody CardRequest card,
            Authentication authentication
    ) {
        CardResponse response = CardMapper.toResponse(cardService.createCard(
                card,
                authentication.getName()
        ));

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @DeleteMapping("/{cardId}")
    public ResponseEntity<Void> deleteCard(
            @PathVariable UUID cardId,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false)
            String establishmentId
    ) {
        cardService.deleteCard(cardId, authentication.getName(), establishmentId);
        return ResponseEntity.noContent().build();
    }
}