-- =============================================================================
-- Relatório de assinaturas que exigem revisão manual. SOMENTE LEITURA.
--   psql -X -f database/checks/V4-ambiguous-subscriptions.sql "<url do banco>"
-- =============================================================================

\echo '1. Assinaturas antigas não migradas: dono com mais de um estabelecimento OWNER'
SELECT u.id AS usuario, u.email, u.subscription_id, u.subscription_active,
       string_agg(e.id || ' (' || e.name || ')', ', ' ORDER BY e.name) AS estabelecimentos
FROM public.users u
JOIN public.user_establishments ue ON ue.user_id = u.id AND ue.role = 'OWNER'
JOIN public.establishments e ON e.id = ue.establishment_id
WHERE u.subscription_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM public.establishment_subscriptions s
      WHERE s.stripe_subscription_id = u.subscription_id
  )
GROUP BY u.id, u.email, u.subscription_id, u.subscription_active
HAVING count(*) > 1;

\echo '2. Assinaturas pendentes de associação (dono sem estabelecimento ou ambíguo)'
SELECT s.id, s.stripe_subscription_id, s.stripe_status, u.email AS dono,
       (SELECT count(*) FROM public.user_establishments ue
        WHERE ue.user_id = s.owner_user_id AND ue.role = 'OWNER') AS estabelecimentos_owner
FROM public.establishment_subscriptions s
LEFT JOIN public.users u ON u.id = s.owner_user_id
WHERE s.establishment_id IS NULL;
