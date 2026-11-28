-- =============================================================================
-- V4__migrate_legacy_subscriptions
--
-- Move as assinaturas antigas (users.subscription_id) para a assinatura do
-- estabelecimento:
--   * dono com exatamente um estabelecimento OWNER: associada a ele;
--   * dono sem estabelecimento: pendente de associação (owner_user_id), será
--     associada ao primeiro estabelecimento que ele criar;
--   * dono com mais de um estabelecimento OWNER: NÃO migrada. Revisão manual:
--     database/checks/V4-ambiguous-subscriptions.sql.
--
-- O legado só guarda um booleano. Status migrado: 'active' (assinatura ativa)
-- ou 'legacy_inactive' (tratado como RESTRICTED). status_event_at recebe o
-- marco zero para que qualquer evento real da Stripe prevaleça.
-- As colunas antigas de users ficam intactas.
-- =============================================================================

WITH owners AS (
    SELECT user_id,
           count(*)                         AS establishments,
           min(establishment_id::text)::uuid AS establishment_id
    FROM public.user_establishments
    WHERE role = 'OWNER'
    GROUP BY user_id
)
INSERT INTO public.establishment_subscriptions (
    id, establishment_id, owner_user_id, stripe_subscription_id, stripe_customer_id,
    stripe_status, cancel_at_period_end, status_event_at, updated_at
)
SELECT gen_random_uuid(),
       CASE WHEN o.establishments = 1 THEN o.establishment_id END,
       u.id,
       u.subscription_id,
       u.stripe_customer_id,
       CASE WHEN u.subscription_active THEN 'active' ELSE 'legacy_inactive' END,
       false,
       TIMESTAMPTZ '1970-01-01 00:00:00+00',
       now()
FROM public.users u
LEFT JOIN owners o ON o.user_id = u.id
WHERE u.subscription_id IS NOT NULL
  AND coalesce(o.establishments, 0) <= 1
ON CONFLICT DO NOTHING;

DO $$
DECLARE
    ambiguous integer;
BEGIN
    SELECT count(*) INTO ambiguous
    FROM public.users u
    WHERE u.subscription_id IS NOT NULL
      AND (SELECT count(*) FROM public.user_establishments ue
           WHERE ue.user_id = u.id AND ue.role = 'OWNER') > 1;

    IF ambiguous > 0 THEN
        RAISE NOTICE 'V4: % assinatura(s) com mais de um estabelecimento OWNER não foram migradas. Revise com database/checks/V4-ambiguous-subscriptions.sql.', ambiguous;
    END IF;
END $$;
