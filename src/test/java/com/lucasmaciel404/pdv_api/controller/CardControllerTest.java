package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.exception.GlobalExceptionHandler;
import com.lucasmaciel404.pdv_api.model.CardModel;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.service.CardService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Contrato JSON de GET/POST /card: DTO, sem a entidade nem o estabelecimento aninhado. */
class CardControllerTest {

    private static final UUID EST = UUID.randomUUID();

    private CardService service;
    private MockMvc mockMvc;
    private final UsernamePasswordAuthenticationToken auth =
            new UsernamePasswordAuthenticationToken("owner@test.com", null, List.of());

    @BeforeEach
    void setUp() {
        service = mock(CardService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new CardController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void listReturnsOnlyTheCardFields() throws Exception {
        CardModel card = card("NFC-1");
        when(service.getCardsByEstablishment(eq("owner@test.com"), any())).thenReturn(List.of(card));

        mockMvc.perform(get("/card").principal(auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(card.getId().toString()))
                .andExpect(jsonPath("$[0].cardCode").value("NFC-1"))
                .andExpect(jsonPath("$[0].active").value(true))
                .andExpect(jsonPath("$[0].createdAt").exists())
                .andExpect(jsonPath("$[0].establishmentId").value(EST.toString()))
                .andExpect(jsonPath("$[0].establishment").doesNotExist())
                .andExpect(jsonPath("$[0].hibernateLazyInitializer").doesNotExist());
    }

    @Test
    void createReturns201WithTheSameShape() throws Exception {
        CardModel card = card("NFC-2");
        when(service.createCard(any(), eq("owner@test.com"))).thenReturn(card);

        mockMvc.perform(post("/card").principal(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardId\":\"NFC-2\",\"active\":true,\"estabilishment\":\"" + EST + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(card.getId().toString()))
                .andExpect(jsonPath("$.cardCode").value("NFC-2"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.establishmentId").value(EST.toString()))
                .andExpect(jsonPath("$.establishment").doesNotExist());
    }

    private static CardModel card(String code) {
        Establishment establishment = new Establishment();
        establishment.setId(EST);
        establishment.setName("Bar secreto");
        CardModel card = new CardModel();
        card.setId(UUID.randomUUID());
        card.setCardCode(code);
        card.setActive(true);
        card.setCreatedAt(LocalDateTime.now());
        card.setEstablishment(establishment);
        return card;
    }
}
