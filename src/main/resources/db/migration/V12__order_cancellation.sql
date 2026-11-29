-- =============================================================================
-- V12: registro do cancelamento de comandas (OPEN -> CANCELED).
--
-- * Só acrescenta: três colunas anuláveis, uma FK e um CHECK. Nenhuma coluna,
--   tabela, índice ou dado existente é alterado ou removido.
-- * orders.status já aceita 'CANCELED' desde a V1 (orders_status_check); os
--   índices parciais da V2 (ux_orders_open_table / ux_orders_open_card) só
--   consideram status = 'OPEN', então a comanda cancelada deixa a mesa e o
--   cartão livres, como no fechamento.
-- * O CHECK é NOT VALID: vale para toda linha inserida ou alterada a partir
--   daqui, sem reprovar uma eventual linha CANCELED antiga (nenhuma rota
--   produzia esse status antes desta versão).
-- * Mesmo padrão de order_payments (V6: canceled_at, canceled_by, cancel_reason).
-- =============================================================================

ALTER TABLE public.orders
    ADD COLUMN canceled_at timestamp(6) with time zone,
    ADD COLUMN canceled_by uuid,
    ADD COLUMN cancel_reason character varying(255);

ALTER TABLE public.orders
    ADD CONSTRAINT fk_orders_canceled_by
        FOREIGN KEY (canceled_by) REFERENCES public.users (id);

ALTER TABLE public.orders
    ADD CONSTRAINT ck_orders_canceled_metadata
        CHECK (status <> 'CANCELED' OR (canceled_at IS NOT NULL AND canceled_by IS NOT NULL)) NOT VALID;
