package com.lucasmaciel404.pdv_api.dto.response;

import com.lucasmaciel404.pdv_api.dto.enums.model.OrderStatusEnum;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Situação financeira da comanda, calculada no servidor.
 *
 * @param paidAmount      soma dos pagamentos CONFIRMED
 * @param pendingAmount   soma dos DEVICE_REPORTED (aguardando conciliação)
 * @param balanceDue      total - pago; a comanda só fecha com zero
 * @param availableToPay  total - pago - pendente; limite de um novo pagamento
 * @param canClose        comanda aberta e saldo zero
 * @param legacyUntracked comanda encerrada pelo fluxo anterior à T9, sem
 *                        histórico financeiro: saldo 0 e lista de pagamentos vazia
 */
public record OrderFinancialSummaryResponse(
        UUID orderId,
        OrderStatusEnum status,
        BigDecimal subtotal,
        BigDecimal serviceFeePercentage,
        boolean serviceFeeWaived,
        BigDecimal serviceFeeAmount,
        BigDecimal total,
        BigDecimal paidAmount,
        BigDecimal pendingAmount,
        BigDecimal balanceDue,
        BigDecimal availableToPay,
        boolean canClose,
        boolean legacyUntracked,
        List<OrderPaymentResponse> payments
) {
}
