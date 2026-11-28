package com.lucasmaciel404.pdv_api.service.subscription;

/** Estado operacional do estabelecimento derivado da assinatura. */
public enum SubscriptionAccess {
    /** Assinatura em dia. */
    OPERATIONAL,
    /** Inadimplente (past_due) dentro dos 7 dias de carência: continua operacional. */
    GRACE,
    /** Sem assinatura válida: consultas e resolução de operações já iniciadas. */
    RESTRICTED
}
