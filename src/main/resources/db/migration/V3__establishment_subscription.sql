-- =============================================================================
-- V3__establishment_subscription
--
-- A assinatura pertence ao estabelecimento. O estado é calculado pelo Backend
-- a partir dos eventos da Stripe (relógio do servidor e horário dos eventos
-- da Stripe, nunca o horário do dispositivo).
--
-- Somente cria estruturas. A migração das assinaturas atuais (guardadas no
-- usuário) depende de decisão de negócio e virá em migração própria.
-- =============================================================================

CREATE TABLE public.establishment_subscriptions (
    id                      uuid         NOT NULL,
    -- Nulo enquanto a assinatura está pendente de associação (feita antes do
    -- primeiro estabelecimento). Nesse caso owner_user_id identifica o dono.
    establishment_id        uuid,
    owner_user_id           uuid,
    stripe_subscription_id  varchar(255) NOT NULL,
    stripe_customer_id      varchar(255),
    stripe_status           varchar(50)  NOT NULL,
    current_period_end      timestamp(6) with time zone,
    cancel_at_period_end    boolean      NOT NULL DEFAULT false,
    -- Início da inadimplência atual (status past_due). Base da carência de 7 dias.
    past_due_since          timestamp(6) with time zone,
    -- Horário (Stripe) do evento que definiu o status atual: ordena eventos.
    status_event_at         timestamp(6) with time zone NOT NULL,
    -- Último horário (Stripe) em que a assinatura sabidamente não estava past_due.
    last_non_past_due_at    timestamp(6) with time zone,
    updated_at              timestamp(6) with time zone NOT NULL,
    CONSTRAINT establishment_subscriptions_pkey PRIMARY KEY (id),
    CONSTRAINT uk_establishment_subscriptions_establishment UNIQUE (establishment_id),
    CONSTRAINT uk_establishment_subscriptions_stripe_subscription UNIQUE (stripe_subscription_id),
    CONSTRAINT fk_establishment_subscriptions_establishment
        FOREIGN KEY (establishment_id) REFERENCES public.establishments (id),
    CONSTRAINT fk_establishment_subscriptions_owner_user
        FOREIGN KEY (owner_user_id) REFERENCES public.users (id),
    CONSTRAINT ck_establishment_subscriptions_target
        CHECK (establishment_id IS NOT NULL OR owner_user_id IS NOT NULL)
);

-- Eventos da Stripe já processados: impede reprocessar entregas repetidas.
CREATE TABLE public.stripe_events (
    event_id          varchar(255) NOT NULL,
    type              varchar(100) NOT NULL,
    event_created_at  timestamp(6) with time zone NOT NULL,
    received_at       timestamp(6) with time zone NOT NULL,
    outcome           varchar(30)  NOT NULL,
    CONSTRAINT stripe_events_pkey PRIMARY KEY (event_id)
);
