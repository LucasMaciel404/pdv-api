-- =============================================================================
-- V13: estornos de pagamentos de comandas fechadas.
--
-- * Só acrescenta uma tabela nova; order_payments, orders e o histórico
--   financeiro não são alterados. O pagamento original continua como foi
--   registrado (valor, status CONFIRMED, quem recebeu e quando).
-- * Fluxo manual: o CardOrder não tem integração programática de estorno com a
--   InfinitePay (o Tap é só um deep link, sem chave de API nem rota de
--   estorno documentada). O estorno nasce PENDING e só vira CONFIRMED quando o
--   OWNER confirma que o valor foi devolvido (em dinheiro ou no app/suporte da
--   InfinitePay). Pendente nunca conta como devolvido.
-- * Status: PENDING -> CONFIRMED | FAILED | CANCELED (todos finais).
-- * A soma dos estornos (CONFIRMED + PENDING) nunca passa do valor do
--   pagamento: garantido pelo serviço com o lock da comanda. O banco garante
--   valor positivo, uma única solicitação PENDING por pagamento e a
--   idempotência por client_request_id.
-- =============================================================================

CREATE TABLE public.order_payment_refunds (
    id uuid NOT NULL,
    establishment_id uuid NOT NULL,
    order_id uuid NOT NULL,
    payment_id uuid NOT NULL,
    -- Meio do pagamento original (snapshot): CASH ou INFINITEPAY_TAP.
    payment_method character varying(30) NOT NULL,
    amount numeric(12,2) NOT NULL,
    status character varying(20) NOT NULL,
    reason character varying(255) NOT NULL,
    client_request_id uuid,
    requested_at timestamp(6) with time zone NOT NULL,
    requested_by uuid NOT NULL,
    confirmed_at timestamp(6) with time zone,
    confirmed_by uuid,
    -- Referência informada pelo OWNER (ex.: identificador do estorno no app InfinitePay).
    provider_reference character varying(100),
    -- Encerramento sem devolução (FAILED ou CANCELED): quando, quem e o motivo.
    resolved_at timestamp(6) with time zone,
    resolved_by uuid,
    failure_reason character varying(255),
    CONSTRAINT pk_order_payment_refunds PRIMARY KEY (id),
    CONSTRAINT fk_refund_order_same_establishment
        FOREIGN KEY (order_id, establishment_id) REFERENCES public.orders (id, establishment_id),
    CONSTRAINT fk_refund_payment FOREIGN KEY (payment_id) REFERENCES public.order_payments (id),
    CONSTRAINT fk_refund_requested_by FOREIGN KEY (requested_by) REFERENCES public.users (id),
    CONSTRAINT fk_refund_confirmed_by FOREIGN KEY (confirmed_by) REFERENCES public.users (id),
    CONSTRAINT fk_refund_resolved_by FOREIGN KEY (resolved_by) REFERENCES public.users (id),
    CONSTRAINT ck_refund_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_refund_status CHECK (status IN ('PENDING', 'CONFIRMED', 'FAILED', 'CANCELED')),
    CONSTRAINT ck_refund_payment_method CHECK (payment_method IN ('CASH', 'INFINITEPAY_TAP')),
    CONSTRAINT ck_refund_confirmed
        CHECK (status <> 'CONFIRMED' OR (confirmed_at IS NOT NULL AND confirmed_by IS NOT NULL)),
    CONSTRAINT ck_refund_resolved
        CHECK (status NOT IN ('FAILED', 'CANCELED') OR (resolved_at IS NOT NULL AND resolved_by IS NOT NULL)),
    CONSTRAINT ck_refund_failure_reason CHECK (status <> 'FAILED' OR failure_reason IS NOT NULL)
);

CREATE INDEX ix_order_payment_refunds_order ON public.order_payment_refunds (order_id, requested_at);

CREATE INDEX ix_order_payment_refunds_payment ON public.order_payment_refunds (payment_id);

CREATE UNIQUE INDEX ux_order_payment_refunds_client_request
    ON public.order_payment_refunds (establishment_id, client_request_id)
    WHERE client_request_id IS NOT NULL;

-- No máximo uma solicitação pendente por pagamento.
CREATE UNIQUE INDEX ux_order_payment_refunds_one_pending
    ON public.order_payment_refunds (payment_id)
    WHERE status = 'PENDING';
