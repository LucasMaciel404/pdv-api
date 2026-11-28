-- =============================================================================
-- V5: pagamentos de comanda (T9)
--
-- * Modalidade (method) separada do provedor (provider), para receber a Stone
--   no futuro sem mudar o modelo.
-- * CASH: registrado e confirmado pelo WAITER/OWNER; troco calculado pelo
--   servidor (received_amount = amount + change_amount).
-- * INFINITEPAY_TAP: o dispositivo só informa (DEVICE_REPORTED). A
--   confirmação é a conciliação manual do OWNER; deep link nunca é prova.
-- * O pagamento pertence ao mesmo estabelecimento da comanda (FK composta).
-- * client_request_id: repetição segura da mesma requisição pelo Mobile.
-- * Dispensa da taxa de serviço registrada na comanda (somente OWNER).
-- =============================================================================

ALTER TABLE public.orders
    ADD COLUMN service_fee_waived boolean NOT NULL DEFAULT false,
    ADD COLUMN service_fee_waived_by uuid,
    ADD COLUMN service_fee_waived_at timestamp(6) with time zone,
    -- Percentual congelado no primeiro pagamento (service_fee_percentage tem
    -- default 0 nas comandas abertas e não indica congelamento).
    ADD COLUMN service_fee_percentage_frozen boolean NOT NULL DEFAULT false;

ALTER TABLE public.orders
    ADD CONSTRAINT fk_orders_service_fee_waived_by
        FOREIGN KEY (service_fee_waived_by) REFERENCES public.users (id);

ALTER TABLE public.orders
    ADD CONSTRAINT uk_orders_id_establishment UNIQUE (id, establishment_id);

CREATE TABLE public.order_payments (
    id uuid NOT NULL,
    order_id uuid NOT NULL,
    establishment_id uuid NOT NULL,
    method character varying(32) NOT NULL,
    provider character varying(32) NOT NULL,
    status character varying(32) NOT NULL,
    amount numeric(12,2) NOT NULL,
    received_amount numeric(12,2),
    change_amount numeric(12,2),
    transaction_nsu character varying(100),
    authorization_code character varying(100),
    client_request_id uuid,
    created_by uuid NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    confirmed_by uuid,
    confirmed_at timestamp(6) with time zone,
    rejected_by uuid,
    rejected_at timestamp(6) with time zone,
    rejection_reason character varying(255),
    CONSTRAINT pk_order_payments PRIMARY KEY (id),
    CONSTRAINT fk_order_payments_order_same_establishment
        FOREIGN KEY (order_id, establishment_id) REFERENCES public.orders (id, establishment_id),
    CONSTRAINT fk_order_payments_establishment
        FOREIGN KEY (establishment_id) REFERENCES public.establishments (id),
    CONSTRAINT fk_order_payments_created_by FOREIGN KEY (created_by) REFERENCES public.users (id),
    CONSTRAINT fk_order_payments_confirmed_by FOREIGN KEY (confirmed_by) REFERENCES public.users (id),
    CONSTRAINT fk_order_payments_rejected_by FOREIGN KEY (rejected_by) REFERENCES public.users (id),
    CONSTRAINT ck_order_payments_method CHECK (method IN ('CASH', 'INFINITEPAY_TAP')),
    CONSTRAINT ck_order_payments_provider CHECK (provider IN ('MANUAL', 'INFINITEPAY')),
    CONSTRAINT ck_order_payments_status CHECK (status IN ('CONFIRMED', 'DEVICE_REPORTED', 'REJECTED')),
    CONSTRAINT ck_order_payments_amount CHECK (amount > 0),
    CONSTRAINT ck_order_payments_cash CHECK (
        method <> 'CASH' OR (
            provider = 'MANUAL'
            AND status = 'CONFIRMED'
            AND received_amount IS NOT NULL
            AND change_amount IS NOT NULL
            AND change_amount >= 0
            AND received_amount = amount + change_amount
        )
    ),
    CONSTRAINT ck_order_payments_tap CHECK (
        method <> 'INFINITEPAY_TAP' OR (
            provider = 'INFINITEPAY'
            AND received_amount IS NULL
            AND change_amount IS NULL
        )
    ),
    CONSTRAINT ck_order_payments_confirmed CHECK (
        status <> 'CONFIRMED' OR (confirmed_at IS NOT NULL AND confirmed_by IS NOT NULL)
    ),
    CONSTRAINT ck_order_payments_rejected CHECK (
        status <> 'REJECTED' OR (rejected_at IS NOT NULL AND rejected_by IS NOT NULL)
    )
);

CREATE INDEX ix_order_payments_order ON public.order_payments (order_id);

CREATE UNIQUE INDEX ux_order_payments_client_request
    ON public.order_payments (establishment_id, client_request_id)
    WHERE client_request_id IS NOT NULL;
