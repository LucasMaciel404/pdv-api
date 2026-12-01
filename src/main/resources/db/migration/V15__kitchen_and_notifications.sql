-- =============================================================================
-- V15: módulo de cozinha (KDS) e notificações persistentes.
--
-- * Aditiva: o CHECK de papéis do vínculo é recriado com o novo valor KITCHEN
--   (os valores anteriores continuam aceitos) e quatro tabelas novas são
--   criadas. Nenhuma coluna, índice ou dado existente é removido.
-- * kitchens: no máximo uma cozinha por estabelecimento
--   (uk_kitchens_establishment). next_ticket_number é o contador da fila: o
--   serviço trava a linha da cozinha (SELECT ... FOR UPDATE) para numerar cada
--   envio, então a numeração é estável e sem repetição mesmo com envios
--   simultâneos (garantido também por uk_kitchen_tickets_number).
-- * kitchen_tickets: um registro por envio de itens à cozinha (POST
--   /order/items). Guarda o snapshot do que a cozinha precisa exibir (mesa,
--   cartão, nome de quem enviou), para que alterações posteriores no cadastro
--   não mudem o histórico. A FK composta com orders garante que o ticket e a
--   comanda são do mesmo estabelecimento.
-- * kitchen_ticket_items: snapshot dos produtos enviados (nome e quantidade),
--   com observação opcional.
-- * notifications: notificações por usuário. uk_notifications_ticket_event
--   impede duas notificações do mesmo tipo para o mesmo ticket e
--   destinatário (retentativas e atualizações repetidas).
-- =============================================================================

ALTER TABLE public.user_establishments
    DROP CONSTRAINT user_establishments_role_check;

ALTER TABLE public.user_establishments
    ADD CONSTRAINT user_establishments_role_check
        CHECK (role IN ('USER', 'WAITER', 'OWNER', 'KITCHEN'));

-- -----------------------------------------------------------------------------
-- Cozinha
-- -----------------------------------------------------------------------------

CREATE TABLE public.kitchens (
    id uuid NOT NULL,
    establishment_id uuid NOT NULL,
    name character varying(100) NOT NULL,
    next_ticket_number bigint NOT NULL DEFAULT 1,
    created_at timestamp(6) with time zone NOT NULL,
    created_by uuid NOT NULL,
    CONSTRAINT pk_kitchens PRIMARY KEY (id),
    CONSTRAINT uk_kitchens_establishment UNIQUE (establishment_id),
    -- Alvo da FK composta dos tickets (cozinha + estabelecimento).
    CONSTRAINT uk_kitchens_id_establishment UNIQUE (id, establishment_id),
    CONSTRAINT fk_kitchens_establishment FOREIGN KEY (establishment_id) REFERENCES public.establishments (id),
    CONSTRAINT fk_kitchens_created_by FOREIGN KEY (created_by) REFERENCES public.users (id),
    CONSTRAINT ck_kitchens_next_ticket_number CHECK (next_ticket_number > 0)
);

-- -----------------------------------------------------------------------------
-- Tickets de produção
-- -----------------------------------------------------------------------------

CREATE TABLE public.kitchen_tickets (
    id uuid NOT NULL,
    kitchen_id uuid NOT NULL,
    establishment_id uuid NOT NULL,
    order_id uuid NOT NULL,
    -- Sequencial por cozinha: critério de ordenação da fila.
    ticket_number bigint NOT NULL,
    table_number integer,
    card_code character varying(255),
    sent_by uuid NOT NULL,
    sent_by_name character varying(100) NOT NULL,
    sent_at timestamp(6) with time zone NOT NULL,
    status character varying(20) NOT NULL,
    status_changed_at timestamp(6) with time zone NOT NULL,
    preparation_started_at timestamp(6) with time zone,
    preparation_started_by uuid,
    ready_at timestamp(6) with time zone,
    ready_by uuid,
    canceled_at timestamp(6) with time zone,
    CONSTRAINT pk_kitchen_tickets PRIMARY KEY (id),
    CONSTRAINT uk_kitchen_tickets_number UNIQUE (kitchen_id, ticket_number),
    CONSTRAINT fk_kitchen_tickets_kitchen
        FOREIGN KEY (kitchen_id, establishment_id) REFERENCES public.kitchens (id, establishment_id),
    CONSTRAINT fk_kitchen_tickets_order
        FOREIGN KEY (order_id, establishment_id) REFERENCES public.orders (id, establishment_id),
    CONSTRAINT fk_kitchen_tickets_sent_by FOREIGN KEY (sent_by) REFERENCES public.users (id),
    CONSTRAINT fk_kitchen_tickets_started_by FOREIGN KEY (preparation_started_by) REFERENCES public.users (id),
    CONSTRAINT fk_kitchen_tickets_ready_by FOREIGN KEY (ready_by) REFERENCES public.users (id),
    CONSTRAINT ck_kitchen_tickets_status
        CHECK (status IN ('RECEIVED', 'IN_PREPARATION', 'READY', 'CANCELED')),
    CONSTRAINT ck_kitchen_tickets_ticket_number CHECK (ticket_number > 0),
    CONSTRAINT ck_kitchen_tickets_ready CHECK (status <> 'READY' OR ready_at IS NOT NULL),
    CONSTRAINT ck_kitchen_tickets_canceled CHECK (status <> 'CANCELED' OR canceled_at IS NOT NULL)
);

-- Fila da cozinha: filtro por status e ordem de chegada.
CREATE INDEX ix_kitchen_tickets_queue
    ON public.kitchen_tickets (kitchen_id, status, ticket_number);

-- Tickets da comanda (cancelamento).
CREATE INDEX ix_kitchen_tickets_order ON public.kitchen_tickets (order_id);

CREATE TABLE public.kitchen_ticket_items (
    id uuid NOT NULL,
    ticket_id uuid NOT NULL,
    position integer NOT NULL,
    product_id uuid,
    product_name character varying(255) NOT NULL,
    quantity integer NOT NULL,
    notes character varying(255),
    CONSTRAINT pk_kitchen_ticket_items PRIMARY KEY (id),
    CONSTRAINT uk_kitchen_ticket_items_position UNIQUE (ticket_id, position),
    CONSTRAINT fk_kitchen_ticket_items_ticket FOREIGN KEY (ticket_id) REFERENCES public.kitchen_tickets (id),
    CONSTRAINT fk_kitchen_ticket_items_product FOREIGN KEY (product_id) REFERENCES public.products (id),
    CONSTRAINT ck_kitchen_ticket_items_quantity CHECK (quantity > 0)
);

-- -----------------------------------------------------------------------------
-- Notificações
-- -----------------------------------------------------------------------------

CREATE TABLE public.notifications (
    id uuid NOT NULL,
    recipient_user_id uuid NOT NULL,
    establishment_id uuid NOT NULL,
    type character varying(30) NOT NULL,
    ticket_id uuid,
    order_id uuid,
    ticket_number bigint,
    table_number integer,
    card_code character varying(255),
    message character varying(255) NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    read_at timestamp(6) with time zone,
    CONSTRAINT pk_notifications PRIMARY KEY (id),
    CONSTRAINT fk_notifications_recipient FOREIGN KEY (recipient_user_id) REFERENCES public.users (id),
    CONSTRAINT fk_notifications_establishment FOREIGN KEY (establishment_id) REFERENCES public.establishments (id),
    CONSTRAINT fk_notifications_ticket FOREIGN KEY (ticket_id) REFERENCES public.kitchen_tickets (id),
    CONSTRAINT fk_notifications_order
        FOREIGN KEY (order_id, establishment_id) REFERENCES public.orders (id, establishment_id),
    CONSTRAINT ck_notifications_type CHECK (type IN ('ORDER_READY')),
    CONSTRAINT ck_notifications_order_ready
        CHECK (type <> 'ORDER_READY' OR (ticket_id IS NOT NULL AND order_id IS NOT NULL))
);

-- Uma notificação por tipo, ticket e destinatário.
CREATE UNIQUE INDEX uk_notifications_ticket_event
    ON public.notifications (recipient_user_id, type, ticket_id)
    WHERE ticket_id IS NOT NULL;

-- Lista do usuário no estabelecimento, mais recentes primeiro.
CREATE INDEX ix_notifications_recipient
    ON public.notifications (recipient_user_id, establishment_id, created_at DESC, id DESC);

-- Contagem de não lidas.
CREATE INDEX ix_notifications_unread
    ON public.notifications (recipient_user_id, establishment_id)
    WHERE read_at IS NULL;
