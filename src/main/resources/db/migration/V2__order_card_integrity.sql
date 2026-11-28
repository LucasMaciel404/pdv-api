-- =============================================================================
-- V2__order_card_integrity
--
-- O cartão NFC passa a representar a comanda: ele pertence ao pedido
-- (orders.card_id), e não mais à mesa (tables.card_id).
--
-- Regras garantidas pelo banco:
--   * uma mesa tem no máximo um pedido OPEN;
--   * um cartão está em no máximo um pedido OPEN;
--   * o cartão do pedido é do mesmo estabelecimento do pedido.
--
-- Antes de aplicar em um banco existente, execute
-- database/checks/V2-precheck.sql (somente leitura).
--
-- tables.card_id NÃO é removida: deixa de ser usada pela aplicação, mas os
-- valores ficam preservados para conferência e rollback.
-- =============================================================================

-- 1. Dados que não podem ser migrados automaticamente: aborta sem alterar nada.
DO $$
DECLARE
    duplicated integer;
BEGIN
    SELECT count(*) INTO duplicated
    FROM (
        SELECT table_id
        FROM public.orders
        WHERE status = 'OPEN'
        GROUP BY table_id
        HAVING count(*) > 1
    ) d;

    IF duplicated > 0 THEN
        RAISE EXCEPTION
            'V2 abortada: % mesa(s) com mais de um pedido OPEN. Execute database/checks/V2-precheck.sql e resolva os pedidos duplicados antes de migrar.',
            duplicated;
    END IF;
END $$;

-- 2. Cartão associado ao pedido. IF NOT EXISTS cobre ambientes em que o
--    Hibernate (ddl-auto=update) já criou a coluna antes do Flyway.
ALTER TABLE public.orders ADD COLUMN IF NOT EXISTS card_id uuid;

-- 3. Permite a FK composta (cartão + estabelecimento).
ALTER TABLE public.cards
    ADD CONSTRAINT uk_cards_id_establishment UNIQUE (id, establishment_id);

-- 4. Migração dos vínculos existentes: cada pedido OPEN recebe o cartão que
--    estava na sua mesa, somente quando o cartão é do mesmo estabelecimento.
--    Pedidos CLOSED/CANCELED não têm registro de cartão e ficam com card_id nulo.
UPDATE public.orders o
SET card_id = t.card_id
FROM public.tables t
JOIN public.cards c ON c.id = t.card_id
WHERE o.table_id = t.id
  AND o.status = 'OPEN'
  AND o.card_id IS NULL
  AND c.establishment_id = o.establishment_id;

-- 5. O cartão do pedido precisa ser do mesmo estabelecimento do pedido.
--    (MATCH SIMPLE: pedidos sem cartão não são verificados.)
ALTER TABLE public.orders
    ADD CONSTRAINT fk_orders_card_same_establishment
    FOREIGN KEY (card_id, establishment_id)
    REFERENCES public.cards (id, establishment_id);

-- 6. No máximo um pedido OPEN por mesa e por cartão.
CREATE UNIQUE INDEX ux_orders_open_table
    ON public.orders (table_id)
    WHERE status = 'OPEN';

CREATE UNIQUE INDEX ux_orders_open_card
    ON public.orders (card_id)
    WHERE status = 'OPEN' AND card_id IS NOT NULL;

-- 7. Coluna antiga mantida apenas para conferência e rollback.
COMMENT ON COLUMN public.tables.card_id IS
    'Obsoleta desde V2: o cartão pertence ao pedido (orders.card_id). Mantida para conferência e rollback; remover em migração futura.';
