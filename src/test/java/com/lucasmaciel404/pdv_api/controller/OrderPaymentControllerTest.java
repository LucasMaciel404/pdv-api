package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;
import com.lucasmaciel404.pdv_api.dto.response.OrderFinancialSummaryResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.exception.GlobalExceptionHandler;
import com.lucasmaciel404.pdv_api.service.payment.OrderPaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Contrato HTTP das rotas de pagamento: 201/200, validação e erros padronizados. */
class OrderPaymentControllerTest {

    private static final UUID ORDER = UUID.randomUUID();

    private OrderPaymentService service;
    private MockMvc mockMvc;
    private final UsernamePasswordAuthenticationToken auth =
            new UsernamePasswordAuthenticationToken("waiter@test.com", null, List.of());

    @BeforeEach
    void setUp() {
        service = mock(OrderPaymentService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new OrderPaymentController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void newPaymentIs201AndRepeatedRequestIs200() throws Exception {
        when(service.registerCash(eq(ORDER), any(), eq("waiter@test.com"), any()))
                .thenReturn(new OrderPaymentService.Registration(summary(), true))
                .thenReturn(new OrderPaymentService.Registration(summary(), false));

        String body = "{\"receivedAmount\":50.00,\"clientRequestId\":\"" + UUID.randomUUID() + "\"}";
        cash(body).andExpect(status().isCreated()).andExpect(jsonPath("$.balanceDue").value(0));
        cash(body).andExpect(status().isOk());
    }

    @Test
    void invalidAmountsAre400WithFields() throws Exception {
        cash("{\"amount\":-1,\"receivedAmount\":10.123}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fields[*].field").isArray());

        cash("{}").andExpect(status().isBadRequest());
        verify(service, never()).registerCash(any(), any(), any(), any());
    }

    @Test
    void businessErrorsKeepTheirCode() throws Exception {
        when(service.registerCash(eq(ORDER), any(), any(), any()))
                .thenThrow(new ApiException(HttpStatus.CONFLICT, OrderPaymentService.CODE_PAYMENT_EXCEEDS_BALANCE,
                        "O valor é maior que o saldo disponível."));

        cash("{\"amount\":100.00,\"receivedAmount\":100.00}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(OrderPaymentService.CODE_PAYMENT_EXCEEDS_BALANCE));
    }

    @Test
    void legacyTapRouteIsGoneAndNeverReachesTheService() throws Exception {
        // Corpo completo da rota antiga (valor, NSU, autorização): nada é registrado.
        String legacyBody = "{\"amount\":27.50,\"transactionNsu\":\"NSU-1\",\"authorizationCode\":\"AUT-1\","
                + "\"paymentMethod\":\"DEBIT\",\"orderId\":\"x\"}";
        for (String body : new String[]{legacyBody, "{}", ""}) {
            mockMvc.perform(post("/order/" + ORDER + "/payments/infinitepay-tap")
                            .principal(auth)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isGone())
                    .andExpect(jsonPath("$.code").value(OrderPaymentController.CODE_TAP_LEGACY_ROUTE_REMOVED));
        }
        org.mockito.Mockito.verifyNoInteractions(service);
    }

    private org.springframework.test.web.servlet.ResultActions cash(String body) throws Exception {
        return mockMvc.perform(post("/order/" + ORDER + "/payments/cash")
                .principal(auth)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static OrderFinancialSummaryResponse summary() {
        BigDecimal total = new BigDecimal("27.50");
        BigDecimal zero = new BigDecimal("0.00");
        return new OrderFinancialSummaryResponse(ORDER, OrderStatusEnum.OPEN, new BigDecimal("25.00"),
                BigDecimal.TEN, false, new BigDecimal("2.50"), total, total, zero, zero, zero, true, false, List.of(),
                zero, zero, total, total);
    }
}
