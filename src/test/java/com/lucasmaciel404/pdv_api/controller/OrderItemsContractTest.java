package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.response.GetOrderByCardIdResponse;
import com.lucasmaciel404.pdv_api.dto.response.OrderItemResponse;
import com.lucasmaciel404.pdv_api.dto.response.ProductSummaryResponse;
import com.lucasmaciel404.pdv_api.exception.GlobalExceptionHandler;
import com.lucasmaciel404.pdv_api.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Contrato JSON de POST /order/items: visão da comanda (mesmo formato de GET /order/by-card). */
class OrderItemsContractTest {

    private OrderService service;
    private MockMvc mockMvc;
    private final UsernamePasswordAuthenticationToken auth =
            new UsernamePasswordAuthenticationToken("waiter@test.com", null, List.of());

    @BeforeEach
    void setUp() {
        service = mock(OrderService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new OrderController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void addItemsReturnsTheOrderViewInsteadOfTheEntity() throws Exception {
        UUID orderId = UUID.randomUUID();
        UUID tableId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        var view = new GetOrderByCardIdResponse(orderId.toString(), "OPEN", 3,
                List.of(new OrderItemResponse(UUID.randomUUID(), 2, new BigDecimal("12.50"),
                        new ProductSummaryResponse(productId, "Cerveja", new BigDecimal("12.50")))),
                new BigDecimal("25.00"), new BigDecimal("10.00"), new BigDecimal("2.50"), new BigDecimal("27.50"),
                LocalDateTime.now(), null, false);
        when(service.addItems(eq("NFC-1"), eq(tableId), anyList(), eq("waiter@test.com"), any())).thenReturn(view);

        mockMvc.perform(post("/order/items").principal(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardCode\":\"NFC-1\",\"tableId\":\"" + tableId + "\",\"items\":[{\"productId\":\""
                                + productId + "\",\"quantity\":2,\"price\":0.01}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.tableNumber").value(3))
                .andExpect(jsonPath("$.items[0].price").value(12.50))
                .andExpect(jsonPath("$.items[0].quantity").value(2))
                .andExpect(jsonPath("$.items[0].product.name").value("Cerveja"))
                .andExpect(jsonPath("$.subtotalAmount").value(25.00))
                .andExpect(jsonPath("$.serviceFeeAmount").value(2.50))
                .andExpect(jsonPath("$.totalAmount").value(27.50))
                .andExpect(jsonPath("$.serviceFeeWaived").value(false))
                .andExpect(jsonPath("$.table").doesNotExist())
                .andExpect(jsonPath("$.establishment").doesNotExist())
                .andExpect(jsonPath("$.id").doesNotExist());
        // A entidade não é mais devolvida: o caminho antigo nem é chamado pelo controller.
        verify(service, never()).addItemsToOrder(any(), any(), any(), any(), any());
    }
}
