-- =============================================================================
-- V10: retornos do InfiniteTap tardios ou divergentes (aditiva).
--
-- * Retorno recebido depois de CANCELED/REJECTED (tardio) ou com NSU diferente
--   do já registrado (divergente) não altera o pagamento: os dados vão para
--   order_payment_device_incidents, tabela só de inserção, ligada a um evento
--   de auditoria próprio. Os dados originais do pagamento ficam intactos.
-- * O documento devolvido pelo app é guardado criptografado (mesmo formato da
--   V9). fingerprint é o SHA-256 do retorno normalizado: o mesmo retorno
--   repetido não gera um segundo registro.
-- =============================================================================

ALTER TABLE public.order_audit_events DROP CONSTRAINT ck_order_audit_action;
ALTER TABLE public.order_audit_events
    ADD CONSTRAINT ck_order_audit_action CHECK (action IN (
        'ITEM_REMOVED', 'SERVICE_FEE_WAIVED', 'SERVICE_FEE_RESTORED',
        'TAP_STARTED', 'TAP_DEVICE_REPORTED', 'TAP_CONFIRMED', 'TAP_REJECTED', 'TAP_CANCELED',
        'TAP_DEVICE_REPORT_REJECTED', 'TAP_DEVICE_REPORT_LATE', 'TAP_DEVICE_REPORT_DIVERGENT'
    ));

CREATE TABLE public.order_payment_device_incidents (
    id uuid NOT NULL,
    establishment_id uuid NOT NULL,
    order_id uuid NOT NULL,
    payment_id uuid NOT NULL,
    audit_event_id uuid NOT NULL,
    kind character varying(20) NOT NULL,
    payment_status character varying(20) NOT NULL,
    reported_order_id character varying(100),
    transaction_nsu character varying(100),
    authorization_code character varying(100),
    card_brand character varying(40),
    device_user_id character varying(100),
    device_access_id character varying(100),
    merchant_handle character varying(100),
    merchant_document character varying(255),
    device_warning character varying(255),
    fingerprint character varying(64) NOT NULL,
    reported_by uuid NOT NULL,
    reported_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT pk_order_payment_device_incidents PRIMARY KEY (id),
    CONSTRAINT fk_tap_incident_order_same_establishment
        FOREIGN KEY (order_id, establishment_id) REFERENCES public.orders (id, establishment_id),
    CONSTRAINT fk_tap_incident_payment FOREIGN KEY (payment_id) REFERENCES public.order_payments (id),
    CONSTRAINT fk_tap_incident_audit_event FOREIGN KEY (audit_event_id) REFERENCES public.order_audit_events (id),
    CONSTRAINT fk_tap_incident_reported_by FOREIGN KEY (reported_by) REFERENCES public.users (id),
    CONSTRAINT ux_tap_incident_fingerprint UNIQUE (payment_id, fingerprint),
    CONSTRAINT ck_tap_incident_kind CHECK (kind IN ('LATE', 'DIVERGENT')),
    CONSTRAINT ck_tap_incident_payment_status
        CHECK (payment_status IN ('DEVICE_REPORTED', 'CONFIRMED', 'REJECTED', 'CANCELED')),
    CONSTRAINT ck_tap_incident_kind_status CHECK (
        (kind = 'LATE' AND payment_status IN ('REJECTED', 'CANCELED'))
            OR (kind = 'DIVERGENT' AND payment_status IN ('DEVICE_REPORTED', 'CONFIRMED'))
    ),
    CONSTRAINT ck_tap_incident_merchant_document_encrypted
        CHECK (merchant_document IS NULL OR merchant_document LIKE 'enc:%')
);

CREATE INDEX ix_tap_incident_payment ON public.order_payment_device_incidents (payment_id, reported_at);
