package com.lucasmaciel404.pdv_api.dto.enums.model;

/**
 * Papel do usuário. Por estabelecimento ({@code UserEstablishment}) valem
 * OWNER, WAITER e KITCHEN; USER é o papel global de toda conta.
 *
 * <ul>
 *   <li>OWNER: administração completa do estabelecimento.</li>
 *   <li>WAITER: operação do PDV (comandas, itens, dinheiro) e notificações
 *       dos próprios envios à cozinha.</li>
 *   <li>KITCHEN: somente a operação da cozinha (fila de produção e estados de
 *       preparo). Sem acesso a pedidos, pagamentos, dashboard, membros ou
 *       configurações.</li>
 * </ul>
 */
public enum UserRoleEnum {
    USER,
    WAITER,
    OWNER,
    KITCHEN
}
