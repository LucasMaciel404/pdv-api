-- =============================================================================
-- V1__baseline
--
-- Schema existente antes do Flyway, reproduzido EXATAMENTE a partir do snapshot
-- do PostgreSQL local (database/baseline/local-docker-schema.sql,
-- PostgreSQL 16.15). Não é derivado das entidades JPA.
--
-- Transformação aplicada ao pg_dump --schema-only, sem alterar nenhuma
-- as linhas SET / set_config(search_path), a criação e o comentário do schema
-- public (que já existe) e os comentários do dump.
--
-- Diferenças conhecidas em relação às entidades, mantidas de propósito:
--   * establishments.default_service_fee_percentage DEFAULT 0.00
--   * tables.active DEFAULT true
--   * ordem física das colunas de establishments, orders e tables
--
-- Em bancos já existentes esta versão NÃO é executada: ela é registrada com
-- "flyway baseline" (baselineVersion=1). Veja database/README.md.
-- =============================================================================


CREATE TABLE public.cards (
    id uuid NOT NULL,
    active boolean,
    card_code character varying(255) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    establishment_id uuid NOT NULL
);

CREATE TABLE public.establishment_join_requests (
    id uuid NOT NULL,
    establishment_id uuid NOT NULL,
    status character varying(255) NOT NULL,
    user_id uuid NOT NULL,
    CONSTRAINT establishment_join_requests_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'ACCEPTED'::character varying, 'REJECTED'::character varying])::text[])))
);

CREATE TABLE public.establishments (
    id uuid NOT NULL,
    active boolean,
    created_at timestamp(6) without time zone NOT NULL,
    name character varying(150) NOT NULL,
    default_service_fee_percentage numeric(5,2) DEFAULT 0.00 NOT NULL
);

CREATE TABLE public.order_items (
    id uuid NOT NULL,
    quantity integer NOT NULL,
    unit_price numeric(10,2) NOT NULL,
    order_id uuid NOT NULL,
    product_id uuid NOT NULL
);

CREATE TABLE public.orders (
    id uuid NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    status character varying(255) NOT NULL,
    establishment_id uuid NOT NULL,
    table_id uuid NOT NULL,
    closed_at timestamp(6) without time zone,
    service_fee_amount numeric(12,2),
    service_fee_percentage numeric(5,2),
    subtotal_amount numeric(12,2),
    total_amount numeric(12,2),
    CONSTRAINT orders_status_check CHECK (((status)::text = ANY ((ARRAY['OPEN'::character varying, 'CLOSED'::character varying, 'CANCELED'::character varying])::text[])))
);

CREATE TABLE public.password_reset_tokens (
    id uuid NOT NULL,
    expires_at timestamp(6) without time zone NOT NULL,
    token character varying(255) NOT NULL,
    used boolean NOT NULL,
    user_id uuid NOT NULL
);

CREATE TABLE public.products (
    id uuid NOT NULL,
    active boolean,
    category character varying(255),
    created_at timestamp(6) without time zone,
    description character varying(255),
    name character varying(255) NOT NULL,
    price numeric(10,2) NOT NULL,
    establishment_id uuid NOT NULL
);

CREATE TABLE public.tables (
    id uuid NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    number integer NOT NULL,
    status character varying(255) NOT NULL,
    card_id uuid,
    establishment_id uuid NOT NULL,
    active boolean DEFAULT true NOT NULL,
    CONSTRAINT tables_status_check CHECK (((status)::text = ANY ((ARRAY['OPEN'::character varying, 'CLOSED'::character varying])::text[])))
);

CREATE TABLE public.user_establishments (
    id uuid NOT NULL,
    role character varying(255) NOT NULL,
    establishment_id uuid NOT NULL,
    user_id uuid NOT NULL,
    CONSTRAINT user_establishments_role_check CHECK (((role)::text = ANY ((ARRAY['USER'::character varying, 'WAITER'::character varying, 'OWNER'::character varying])::text[])))
);

CREATE TABLE public.users (
    id uuid NOT NULL,
    active boolean,
    created_at timestamp(6) without time zone NOT NULL,
    email character varying(100) NOT NULL,
    name character varying(100) NOT NULL,
    password character varying(255) NOT NULL,
    role character varying(255) NOT NULL,
    stripe_customer_id character varying(255),
    subscription_active boolean,
    subscription_date timestamp(6) without time zone,
    subscription_id character varying(255),
    CONSTRAINT users_role_check CHECK (((role)::text = ANY ((ARRAY['USER'::character varying, 'WAITER'::character varying, 'OWNER'::character varying])::text[])))
);

ALTER TABLE ONLY public.cards
    ADD CONSTRAINT cards_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.establishment_join_requests
    ADD CONSTRAINT establishment_join_requests_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.establishments
    ADD CONSTRAINT establishments_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.order_items
    ADD CONSTRAINT order_items_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.orders
    ADD CONSTRAINT orders_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT password_reset_tokens_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.products
    ADD CONSTRAINT products_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tables
    ADD CONSTRAINT tables_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.users
    ADD CONSTRAINT uk6dotkott2kjsp8vw4d0m25fb7 UNIQUE (email);

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT uk71lqwbwtklmljk3qlsugr1mig UNIQUE (token);

ALTER TABLE ONLY public.tables
    ADD CONSTRAINT uk_table_number_establishment UNIQUE (number, establishment_id);

ALTER TABLE ONLY public.tables
    ADD CONSTRAINT ukdl6r72dj16n5f9xqany5aic7w UNIQUE (card_id);

ALTER TABLE ONLY public.cards
    ADD CONSTRAINT ukjsc7wesl9ynfil8esgd54xwo0 UNIQUE (card_code);

ALTER TABLE ONLY public.user_establishments
    ADD CONSTRAINT ukl60f3s2g8dbtkn2925wtv7nq2 UNIQUE (user_id, establishment_id);

ALTER TABLE ONLY public.user_establishments
    ADD CONSTRAINT user_establishments_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.user_establishments
    ADD CONSTRAINT fk13m0paungydtfs1itpcu9jsyu FOREIGN KEY (establishment_id) REFERENCES public.establishments(id);

ALTER TABLE ONLY public.products
    ADD CONSTRAINT fk99gib6u0rm71m4vr6qdfj33is FOREIGN KEY (establishment_id) REFERENCES public.establishments(id);

ALTER TABLE ONLY public.orders
    ADD CONSTRAINT fk9w7m3yp1dtyu3j59ktgdut28t FOREIGN KEY (establishment_id) REFERENCES public.establishments(id);

ALTER TABLE ONLY public.order_items
    ADD CONSTRAINT fkbioxgbv59vetrxe0ejfubep1w FOREIGN KEY (order_id) REFERENCES public.orders(id);

ALTER TABLE ONLY public.tables
    ADD CONSTRAINT fkdjouha2b6o9sn0k2xncyajx25 FOREIGN KEY (establishment_id) REFERENCES public.establishments(id);

ALTER TABLE ONLY public.tables
    ADD CONSTRAINT fkgniap48dmqbvy5qiwwx4kw4qb FOREIGN KEY (card_id) REFERENCES public.cards(id);

ALTER TABLE ONLY public.user_establishments
    ADD CONSTRAINT fkil3okjw0v7p64jwyhb0qd44vp FOREIGN KEY (user_id) REFERENCES public.users(id);

ALTER TABLE ONLY public.cards
    ADD CONSTRAINT fkipylks34v95c9hmnc8sw72uh3 FOREIGN KEY (establishment_id) REFERENCES public.establishments(id);

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT fkk3ndxg5xp6v7wd4gjyusp15gq FOREIGN KEY (user_id) REFERENCES public.users(id);

ALTER TABLE ONLY public.order_items
    ADD CONSTRAINT fkocimc7dtr037rh4ls4l95nlfi FOREIGN KEY (product_id) REFERENCES public.products(id);

ALTER TABLE ONLY public.orders
    ADD CONSTRAINT fkrkhrp1dape261t3x3spj7l5ny FOREIGN KEY (table_id) REFERENCES public.tables(id);
