-- =============================================================================
-- Verificação ANTES da V2 (cartão associado ao pedido). SOMENTE LEITURA.
--
-- Pode ser executado em qualquer banco (local ou produção) sem alterar nada:
--   psql -X -f database/checks/V2-precheck.sql "<url do banco>"
--
-- Cada consulta lista os registros de um tipo de problema. Resultado vazio
-- significa que não há problema daquele tipo.
-- =============================================================================

\echo '1. Mesas com mais de um pedido OPEN (bloqueia a V2: precisa de decisão manual)'
SELECT o.table_id, t.number, t.establishment_id, count(*) AS pedidos_abertos,
       string_agg(o.id::text, ', ' ORDER BY o.created_at) AS pedidos
FROM public.orders o
JOIN public.tables t ON t.id = o.table_id
WHERE o.status = 'OPEN'
GROUP BY o.table_id, t.number, t.establishment_id
HAVING count(*) > 1;

\echo '2. Pedidos OPEN cuja mesa não tem cartão (ficarão sem cartão; a mesa continua ocupada)'
SELECT o.id AS pedido, o.table_id, t.number, o.created_at
FROM public.orders o
JOIN public.tables t ON t.id = o.table_id
WHERE o.status = 'OPEN' AND t.card_id IS NULL;

\echo '3. Cartões vinculados a mesa sem pedido OPEN (vínculo antigo; nada a migrar)'
SELECT t.id AS mesa, t.number, t.card_id, c.card_code
FROM public.tables t
JOIN public.cards c ON c.id = t.card_id
WHERE NOT EXISTS (
    SELECT 1 FROM public.orders o WHERE o.table_id = t.id AND o.status = 'OPEN'
);

\echo '4. Cartão de um estabelecimento vinculado a mesa de outro (não será migrado)'
SELECT t.id AS mesa, t.establishment_id AS estabelecimento_mesa,
       c.id AS cartao, c.establishment_id AS estabelecimento_cartao
FROM public.tables t
JOIN public.cards c ON c.id = t.card_id
WHERE c.establishment_id <> t.establishment_id;

\echo '5. Pedidos cujo estabelecimento difere do estabelecimento da mesa'
SELECT o.id AS pedido, o.status, o.establishment_id AS estabelecimento_pedido,
       t.establishment_id AS estabelecimento_mesa
FROM public.orders o
JOIN public.tables t ON t.id = o.table_id
WHERE o.establishment_id <> t.establishment_id;

\echo '6. Pedidos CLOSED/CANCELED (sem cartão no histórico; ficarão com card_id nulo)'
SELECT o.status, count(*) AS pedidos
FROM public.orders o
WHERE o.status <> 'OPEN'
GROUP BY o.status;

\echo '7. Resumo do que a V2 migrará (pedidos OPEN que recebem o cartão da mesa)'
SELECT o.id AS pedido, t.number AS mesa, c.card_code
FROM public.orders o
JOIN public.tables t ON t.id = o.table_id
JOIN public.cards c ON c.id = t.card_id
WHERE o.status = 'OPEN' AND c.establishment_id = o.establishment_id;
