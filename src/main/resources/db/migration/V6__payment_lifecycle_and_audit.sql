-- =============================================================================
-- V6: ciclo do InfiniteTap e auditoria da comanda (T9). Aditiva sobre a V5.
--
-- * Novos estados de pagamento: PENDING (tentativa iniciada pelo OWNER, reserva
--   o saldo) e CANCELED (desistência do OWNER; libera a reserva). REJECTED
--   continua sendo a recusa na conciliação.
-- * order_audit_events: remoção de itens (com snapshot), dispensa da taxa e
--   etapas do InfiniteTap. Sem registros retroativos.
-- =============================================================================

ALTER TABLE public.order_payments DROP CONSTRAINT ck_order_payments_status;
ALTER TABLE public.order_payments
    ADD CONSTRAINT ck_order_payments_status
        CHECK (status IN ('PENDING', 'DEVICE_REPORTED', 'CONFIRMED', 'REJECTED', 'CANCELED'));

ALTER TABLE public.order_payments
    ADD COLUMN reported_at timestamp(6) with time zone,
    ADD COLUMN canceled_by uuid,
    ADD COLUMN canceled_at timestamp(6) with time zone,
    ADD COLUMN cancel_reason character varying(255);

ALTER TABLE public.order_payments
    ADD CONSTRAINT fk_order_payments_canceled_by FOREIGN KEY (canceled_by) REFERENCES public.users (id),
    ADD CONSTRAINT ck_order_payments_canceled
        CHECK (status <> 'CANCELED' OR (canceled_at IS NOT NULL AND canceled_by IS NOT NULL)),
    -- Dinheiro nunca passa pelo ciclo do Tap.
    ADD CONSTRAINT ck_order_payments_tap_only_states
        CHECK (method = 'INFINITEPAY_TAP' OR status = 'CONFIRMED');

CREATE TABLE public.order_audit_events (
    id uuid NOT NULL,
    establishment_id uuid NOT NULL,
    order_id uuid NOT NULL,
    payment_id uuid,
    action character varying(40) NOT NULL,
    actor_id uuid NOT NULL,
    occurred_at timestamp(6) with time zone NOT NULL,
    order_item_id uuid,
    product_id uuid,
    product_name character varying(255),
    quantity integer,
    unit_price numeric(12,2),
    line_total numeric(12,2),
    amount numeric(12,2),
    reason character varying(255),
    CONSTRAINT pk_order_audit_events PRIMARY KEY (id),
    CONSTRAINT fk_order_audit_order_same_establishment
        FOREIGN KEY (order_id, establishment_id) REFERENCES public.orders (id, establishment_id),
    CONSTRAINT fk_order_audit_payment FOREIGN KEY (payment_id) REFERENCES public.order_payments (id),
    CONSTRAINT fk_order_audit_actor FOREIGN KEY (actor_id) REFERENCES public.users (id),
    CONSTRAINT ck_order_audit_action CHECK (action IN (
        'ITEM_REMOVED', 'SERVICE_FEE_WAIVED', 'SERVICE_FEE_RESTORED',
        'TAP_STARTED', 'TAP_DEVICE_REPORTED', 'TAP_CONFIRMED', 'TAP_REJECTED', 'TAP_CANCELED'
    )),
    CONSTRAINT ck_order_audit_item_snapshot CHECK (
        action <> 'ITEM_REMOVED' OR (order_item_id IS NOT NULL AND product_name IS NOT NULL
            AND quantity IS NOT NULL AND unit_price IS NOT NULL AND line_total IS NOT NULL)
    )
);

CREATE INDEX ix_order_audit_events_order ON public.order_audit_events (order_id, occurred_at);
