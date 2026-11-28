-- =============================================================================
-- V7: contrato do InfiniteTap (documentação oficial). Aditiva sobre V5/V6.
--
-- * Modalidade do cartão (CREDIT/DEBIT) e parcelas definidas no início da
--   tentativa. Distinta de method (INFINITEPAY_TAP) e provider (INFINITEPAY).
-- * Dados devolvidos pelo app InfinitePay na result_url, para conciliação e
--   suporte. NSU e autorização reutilizam transaction_nsu/authorization_code.
-- * Todas as colunas novas aceitam NULL: pagamentos anteriores continuam
--   válidos e nada é preenchido retroativamente.
-- * Nova ação de auditoria: retorno do dispositivo recusado (order_id ausente
--   ou divergente).
-- =============================================================================

ALTER TABLE public.order_payments
    ADD COLUMN tap_payment_method character varying(10),
    ADD COLUMN installments integer,
    ADD COLUMN reported_order_id character varying(100),
    ADD COLUMN card_brand character varying(40),
    ADD COLUMN device_user_id character varying(100),
    ADD COLUMN device_access_id character varying(100),
    ADD COLUMN merchant_handle character varying(100),
    ADD COLUMN merchant_document character varying(32),
    ADD COLUMN device_warning character varying(255);

ALTER TABLE public.order_payments
    ADD CONSTRAINT ck_order_payments_tap_payment_method
        CHECK (tap_payment_method IS NULL OR tap_payment_method IN ('CREDIT', 'DEBIT')),
    ADD CONSTRAINT ck_order_payments_tap_fields_only_tap
        CHECK (method = 'INFINITEPAY_TAP' OR (tap_payment_method IS NULL AND installments IS NULL)),
    ADD CONSTRAINT ck_order_payments_installments_range
        CHECK (installments IS NULL OR installments BETWEEN 1 AND 12),
    ADD CONSTRAINT ck_order_payments_debit_without_installments
        CHECK (tap_payment_method IS DISTINCT FROM 'DEBIT' OR installments IS NULL),
    ADD CONSTRAINT ck_order_payments_credit_with_installments
        CHECK (tap_payment_method IS DISTINCT FROM 'CREDIT' OR installments IS NOT NULL),
    -- Cada parcela de pelo menos R$ 1,00.
    ADD CONSTRAINT ck_order_payments_installment_minimum
        CHECK (installments IS NULL OR amount >= installments * 1.00);

ALTER TABLE public.order_audit_events DROP CONSTRAINT ck_order_audit_action;
ALTER TABLE public.order_audit_events
    ADD CONSTRAINT ck_order_audit_action CHECK (action IN (
        'ITEM_REMOVED', 'SERVICE_FEE_WAIVED', 'SERVICE_FEE_RESTORED',
        'TAP_STARTED', 'TAP_DEVICE_REPORTED', 'TAP_CONFIRMED', 'TAP_REJECTED', 'TAP_CANCELED',
        'TAP_DEVICE_REPORT_REJECTED'
    ));
