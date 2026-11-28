-- =============================================================================
-- Rollback MANUAL da V2__order_card_integrity. Não é uma migração do Flyway.
--
-- Use somente com backup e aprovação. Restaura o modelo anterior (cartão na
-- mesa) a partir de orders.card_id e remove o que a V2 criou.
-- Depois, remova a linha da versão 2 de flyway_schema_history.
-- =============================================================================

BEGIN;

-- Devolve à mesa o cartão das comandas abertas.
UPDATE public.tables t
SET card_id = o.card_id
FROM public.orders o
WHERE o.table_id = t.id
  AND o.status = 'OPEN'
  AND o.card_id IS NOT NULL;

COMMENT ON COLUMN public.tables.card_id IS NULL;

DROP INDEX IF EXISTS public.ux_orders_open_card;
DROP INDEX IF EXISTS public.ux_orders_open_table;
ALTER TABLE public.orders DROP CONSTRAINT IF EXISTS fk_orders_card_same_establishment;
ALTER TABLE public.cards DROP CONSTRAINT IF EXISTS uk_cards_id_establishment;
ALTER TABLE public.orders DROP COLUMN IF EXISTS card_id;

DELETE FROM public.flyway_schema_history WHERE version = '2';

COMMIT;
