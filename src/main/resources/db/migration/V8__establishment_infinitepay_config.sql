-- =============================================================================
-- V8: configuração InfinitePay por estabelecimento. Aditiva sobre V5–V7.
--
-- * establishment_infinitepay_configs: handle e documento (doc_number) da conta
--   InfinitePay de cada estabelecimento. No máximo uma configuração ativa por
--   estabelecimento (índice único parcial). Desativar preserva a linha, que os
--   pagamentos históricos referenciam.
-- * order_payments: snapshot da conta enviada ao app no início da tentativa
--   (sent_handle, sent_doc_number, infinitepay_config_id). Não se mistura com
--   os dados devolvidos pelo dispositivo (merchant_handle, merchant_document).
-- * Documento guardado só com dígitos (CPF 11 ou CNPJ 14). Sem dados
--   retroativos: pagamentos anteriores ficam com o snapshot NULL.
-- =============================================================================

CREATE TABLE public.establishment_infinitepay_configs (
    id uuid NOT NULL,
    establishment_id uuid NOT NULL,
    handle character varying(100) NOT NULL,
    doc_number character varying(14) NOT NULL,
    active boolean NOT NULL DEFAULT true,
    updated_by uuid NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT pk_establishment_infinitepay_configs PRIMARY KEY (id),
    CONSTRAINT fk_infinitepay_config_establishment
        FOREIGN KEY (establishment_id) REFERENCES public.establishments (id),
    CONSTRAINT fk_infinitepay_config_updated_by FOREIGN KEY (updated_by) REFERENCES public.users (id),
    CONSTRAINT uk_infinitepay_config_id_establishment UNIQUE (id, establishment_id),
    CONSTRAINT ck_infinitepay_config_handle CHECK (handle ~ '^[A-Za-z0-9_.-]{1,100}$'),
    CONSTRAINT ck_infinitepay_config_doc_number CHECK (doc_number ~ '^([0-9]{11}|[0-9]{14})$')
);

CREATE UNIQUE INDEX ux_infinitepay_config_active_establishment
    ON public.establishment_infinitepay_configs (establishment_id)
    WHERE active;

ALTER TABLE public.order_payments
    ADD COLUMN infinitepay_config_id uuid,
    ADD COLUMN sent_handle character varying(100),
    ADD COLUMN sent_doc_number character varying(14);

-- A configuração usada pertence ao mesmo estabelecimento do pagamento.
ALTER TABLE public.order_payments
    ADD CONSTRAINT fk_order_payments_infinitepay_config_same_establishment
        FOREIGN KEY (infinitepay_config_id, establishment_id)
        REFERENCES public.establishment_infinitepay_configs (id, establishment_id),
    ADD CONSTRAINT ck_order_payments_account_snapshot_only_tap
        CHECK (method = 'INFINITEPAY_TAP'
               OR (infinitepay_config_id IS NULL AND sent_handle IS NULL AND sent_doc_number IS NULL));
