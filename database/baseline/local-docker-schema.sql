-- #############################################################################
-- SNAPSHOT DO POSTGRESQL LOCAL (Docker: pdv-postgres)
--
-- NÃO é o schema de produção. Não use este arquivo como referência de produção.
--
-- Origem : container pdv-postgres (docker-compose), banco "pdv"
-- Versão : PostgreSQL 16.15 (Debian 16.15-1.pgdg13+2)
-- Gerado : 2026-11-28, somente estrutura (sem dados), com:
--          docker exec pdv-postgres pg_dump -U postgres -d pdv \
--            --schema-only --no-owner --no-privileges --schema=public
--
-- Uso    : fonte de db/migration/V1__baseline.sql e referência dos testes
--          LocalBaselineSchemaTest, que comparam o schema criado pela V1 com
--          este snapshot.
-- #############################################################################

--
-- PostgreSQL database dump
--

\restrict v8aK1ZWKYz7BBlQzQmsG0ZInPyb7TI1wdPKzFCIw5fgLhBFUKWHbZJddQfPwPMh

-- Dumped from database version 16.15 (Debian 16.15-1.pgdg13+2)
-- Dumped by pg_dump version 16.15 (Debian 16.15-1.pgdg13+2)

SET statement_timeout = 0;
SET lock_timeout = 0;
SET idle_in_transaction_session_timeout = 0;
SET client_encoding = 'UTF8';
SET standard_conforming_strings = on;
SELECT pg_catalog.set_config('search_path', '', false);
SET check_function_bodies = false;
SET xmloption = content;
SET client_min_messages = warning;
SET row_security = off;

--
-- Name: public; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA public;


--
-- Name: SCHEMA public; Type: COMMENT; Schema: -; Owner: -
--

COMMENT ON SCHEMA public IS 'standard public schema';


SET default_tablespace = '';

SET default_table_access_method = heap;

--
-- Name: cards; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.cards (
    id uuid NOT NULL,
    active boolean,
    card_code character varying(255) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    establishment_id uuid NOT NULL
);


--
-- Name: establishment_join_requests; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.establishment_join_requests (
    id uuid NOT NULL,
    establishment_id uuid NOT NULL,
    status character varying(255) NOT NULL,
    user_id uuid NOT NULL,
    CONSTRAINT establishment_join_requests_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'ACCEPTED'::character varying, 'REJECTED'::character varying])::text[])))
);


--
-- Name: establishments; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.establishments (
    id uuid NOT NULL,
    active boolean,
    created_at timestamp(6) without time zone NOT NULL,
    name character varying(150) NOT NULL,
    default_service_fee_percentage numeric(5,2) DEFAULT 0.00 NOT NULL
);


--
-- Name: order_items; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.order_items (
    id uuid NOT NULL,
    quantity integer NOT NULL,
    unit_price numeric(10,2) NOT NULL,
    order_id uuid NOT NULL,
    product_id uuid NOT NULL
);


--
-- Name: orders; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: password_reset_tokens; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.password_reset_tokens (
    id uuid NOT NULL,
    expires_at timestamp(6) without time zone NOT NULL,
    token character varying(255) NOT NULL,
    used boolean NOT NULL,
    user_id uuid NOT NULL
);


--
-- Name: products; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: tables; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: user_establishments; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.user_establishments (
    id uuid NOT NULL,
    role character varying(255) NOT NULL,
    establishment_id uuid NOT NULL,
    user_id uuid NOT NULL,
    CONSTRAINT user_establishments_role_check CHECK (((role)::text = ANY ((ARRAY['USER'::character varying, 'WAITER'::character varying, 'OWNER'::character varying])::text[])))
);


--
-- Name: users; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: cards cards_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.cards
    ADD CONSTRAINT cards_pkey PRIMARY KEY (id);


--
-- Name: establishment_join_requests establishment_join_requests_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.establishment_join_requests
    ADD CONSTRAINT establishment_join_requests_pkey PRIMARY KEY (id);


--
-- Name: establishments establishments_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.establishments
    ADD CONSTRAINT establishments_pkey PRIMARY KEY (id);


--
-- Name: order_items order_items_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.order_items
    ADD CONSTRAINT order_items_pkey PRIMARY KEY (id);


--
-- Name: orders orders_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.orders
    ADD CONSTRAINT orders_pkey PRIMARY KEY (id);


--
-- Name: password_reset_tokens password_reset_tokens_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT password_reset_tokens_pkey PRIMARY KEY (id);


--
-- Name: products products_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.products
    ADD CONSTRAINT products_pkey PRIMARY KEY (id);


--
-- Name: tables tables_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tables
    ADD CONSTRAINT tables_pkey PRIMARY KEY (id);


--
-- Name: users uk6dotkott2kjsp8vw4d0m25fb7; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users
    ADD CONSTRAINT uk6dotkott2kjsp8vw4d0m25fb7 UNIQUE (email);


--
-- Name: password_reset_tokens uk71lqwbwtklmljk3qlsugr1mig; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT uk71lqwbwtklmljk3qlsugr1mig UNIQUE (token);


--
-- Name: tables uk_table_number_establishment; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tables
    ADD CONSTRAINT uk_table_number_establishment UNIQUE (number, establishment_id);


--
-- Name: tables ukdl6r72dj16n5f9xqany5aic7w; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tables
    ADD CONSTRAINT ukdl6r72dj16n5f9xqany5aic7w UNIQUE (card_id);


--
-- Name: cards ukjsc7wesl9ynfil8esgd54xwo0; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.cards
    ADD CONSTRAINT ukjsc7wesl9ynfil8esgd54xwo0 UNIQUE (card_code);


--
-- Name: user_establishments ukl60f3s2g8dbtkn2925wtv7nq2; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_establishments
    ADD CONSTRAINT ukl60f3s2g8dbtkn2925wtv7nq2 UNIQUE (user_id, establishment_id);


--
-- Name: user_establishments user_establishments_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_establishments
    ADD CONSTRAINT user_establishments_pkey PRIMARY KEY (id);


--
-- Name: users users_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_pkey PRIMARY KEY (id);


--
-- Name: user_establishments fk13m0paungydtfs1itpcu9jsyu; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_establishments
    ADD CONSTRAINT fk13m0paungydtfs1itpcu9jsyu FOREIGN KEY (establishment_id) REFERENCES public.establishments(id);


--
-- Name: products fk99gib6u0rm71m4vr6qdfj33is; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.products
    ADD CONSTRAINT fk99gib6u0rm71m4vr6qdfj33is FOREIGN KEY (establishment_id) REFERENCES public.establishments(id);


--
-- Name: orders fk9w7m3yp1dtyu3j59ktgdut28t; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.orders
    ADD CONSTRAINT fk9w7m3yp1dtyu3j59ktgdut28t FOREIGN KEY (establishment_id) REFERENCES public.establishments(id);


--
-- Name: order_items fkbioxgbv59vetrxe0ejfubep1w; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.order_items
    ADD CONSTRAINT fkbioxgbv59vetrxe0ejfubep1w FOREIGN KEY (order_id) REFERENCES public.orders(id);


--
-- Name: tables fkdjouha2b6o9sn0k2xncyajx25; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tables
    ADD CONSTRAINT fkdjouha2b6o9sn0k2xncyajx25 FOREIGN KEY (establishment_id) REFERENCES public.establishments(id);


--
-- Name: tables fkgniap48dmqbvy5qiwwx4kw4qb; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tables
    ADD CONSTRAINT fkgniap48dmqbvy5qiwwx4kw4qb FOREIGN KEY (card_id) REFERENCES public.cards(id);


--
-- Name: user_establishments fkil3okjw0v7p64jwyhb0qd44vp; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_establishments
    ADD CONSTRAINT fkil3okjw0v7p64jwyhb0qd44vp FOREIGN KEY (user_id) REFERENCES public.users(id);


--
-- Name: cards fkipylks34v95c9hmnc8sw72uh3; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.cards
    ADD CONSTRAINT fkipylks34v95c9hmnc8sw72uh3 FOREIGN KEY (establishment_id) REFERENCES public.establishments(id);


--
-- Name: password_reset_tokens fkk3ndxg5xp6v7wd4gjyusp15gq; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT fkk3ndxg5xp6v7wd4gjyusp15gq FOREIGN KEY (user_id) REFERENCES public.users(id);


--
-- Name: order_items fkocimc7dtr037rh4ls4l95nlfi; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.order_items
    ADD CONSTRAINT fkocimc7dtr037rh4ls4l95nlfi FOREIGN KEY (product_id) REFERENCES public.products(id);


--
-- Name: orders fkrkhrp1dape261t3x3spj7l5ny; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.orders
    ADD CONSTRAINT fkrkhrp1dape261t3x3spj7l5ny FOREIGN KEY (table_id) REFERENCES public.tables(id);


--
-- PostgreSQL database dump complete
--

\unrestrict v8aK1ZWKYz7BBlQzQmsG0ZInPyb7TI1wdPKzFCIw5fgLhBFUKWHbZJddQfPwPMh

