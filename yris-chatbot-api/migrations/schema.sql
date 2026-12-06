--
-- PostgreSQL database dump
--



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
-- Name: vector; Type: EXTENSION; Schema: -; Owner: -
--

CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public;


--
-- Name: EXTENSION vector; Type: COMMENT; Schema: -; Owner: -
--

COMMENT ON EXTENSION vector IS 'vector data type and ivfflat and hnsw access methods';


SET default_tablespace = '';

SET default_table_access_method = heap;

--
-- Name: alembic_version; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.alembic_version (
    version_num character varying(32) NOT NULL
);


--
-- Name: conversation; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.conversation (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    user_uid uuid,
    anime_id bigint NOT NULL,
    title text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    last_turn_at timestamp with time zone DEFAULT now() NOT NULL,
    summary text,
    summary_through_turn_id bigint,
    visitor_id uuid,
    CONSTRAINT conversation_owner_ck CHECK (((user_uid IS NULL) <> (visitor_id IS NULL)))
);


--
-- Name: model_price; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.model_price (
    id bigint NOT NULL,
    model text NOT NULL,
    input_usd_micro_per_1m bigint,
    cached_input_usd_micro_per_1m bigint,
    output_usd_micro_per_1m bigint,
    embedding_usd_micro_per_1m bigint,
    effective_from timestamp with time zone NOT NULL,
    CONSTRAINT model_price_kind_ck CHECK ((((input_usd_micro_per_1m IS NOT NULL) AND (output_usd_micro_per_1m IS NOT NULL) AND (embedding_usd_micro_per_1m IS NULL)) OR ((embedding_usd_micro_per_1m IS NOT NULL) AND (input_usd_micro_per_1m IS NULL) AND (cached_input_usd_micro_per_1m IS NULL) AND (output_usd_micro_per_1m IS NULL))))
);


--
-- Name: model_price_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

ALTER TABLE public.model_price ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.model_price_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: setting; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.setting (
    id bigint NOT NULL,
    key text NOT NULL,
    value text NOT NULL,
    effective_from timestamp with time zone DEFAULT now() NOT NULL,
    updated_by text NOT NULL,
    CONSTRAINT setting_key_ck CHECK ((key = ANY (ARRAY['quota.limit'::text, 'quota.kind'::text])))
);


--
-- Name: setting_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

ALTER TABLE public.setting ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.setting_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: subtitle_embedding; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.subtitle_embedding (
    fact_id uuid NOT NULL,
    anime_id bigint NOT NULL,
    episode integer NOT NULL,
    fact_type text NOT NULL,
    text text NOT NULL,
    text_src text,
    line_anchors integer[] DEFAULT '{}'::integer[] NOT NULL,
    version_hash text NOT NULL,
    model text NOT NULL,
    embedding public.vector(3072) NOT NULL,
    CONSTRAINT subtitle_embedding_fact_type_ck CHECK ((fact_type = ANY (ARRAY['event'::text, 'death'::text])))
);


--
-- Name: turn; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.turn (
    id bigint NOT NULL,
    conversation_id uuid NOT NULL,
    user_uid uuid,
    question text NOT NULL,
    answer text DEFAULT ''::text NOT NULL,
    evidence jsonb DEFAULT '[]'::jsonb NOT NULL,
    episode_cut_answer integer NOT NULL,
    episode_cut_basis text NOT NULL,
    lang text NOT NULL,
    result text,
    model text,
    embedding_model text,
    prompt_version text,
    prompt_tokens integer DEFAULT 0 NOT NULL,
    cached_tokens integer DEFAULT 0 NOT NULL,
    completion_tokens integer DEFAULT 0 NOT NULL,
    reasoning_tokens integer DEFAULT 0 NOT NULL,
    embedding_tokens integer DEFAULT 0 NOT NULL,
    model_price_id bigint,
    embedding_model_price_id bigint,
    status text DEFAULT 'streaming'::text NOT NULL,
    request_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    visitor_id uuid,
    anime_id bigint NOT NULL,
    trace_id text,
    first_sentence_ms integer,
    duration_ms integer,
    CONSTRAINT turn_duration_ms_ck CHECK ((duration_ms >= 0)),
    CONSTRAINT turn_episode_cut_basis_ck CHECK ((episode_cut_basis = ANY (ARRAY['view'::text, 'progress'::text, 'manual'::text]))),
    CONSTRAINT turn_first_sentence_ms_ck CHECK ((first_sentence_ms >= 0)),
    CONSTRAINT turn_lang_ck CHECK ((lang = ANY (ARRAY['en'::text, 'ko'::text]))),
    CONSTRAINT turn_owner_ck CHECK (((user_uid IS NULL) <> (visitor_id IS NULL))),
    CONSTRAINT turn_result_ck CHECK ((result = ANY (ARRAY['answered'::text, 'absent'::text, 'refused_scope'::text, 'refused_budget'::text, 'aborted'::text]))),
    CONSTRAINT turn_status_ck CHECK ((status = ANY (ARRAY['streaming'::text, 'done'::text, 'aborted'::text])))
);


--
-- Name: turn_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

ALTER TABLE public.turn ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.turn_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: visitor_limit_window; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.visitor_limit_window (
    key_kind text NOT NULL,
    key text NOT NULL,
    band_coarse text,
    band_fine text,
    opened_at timestamp with time zone NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    answered integer DEFAULT 0 NOT NULL,
    guard_refused integer DEFAULT 0 NOT NULL,
    CONSTRAINT visitor_limit_window_key_kind_ck CHECK ((key_kind = ANY (ARRAY['visitor'::text, 'ip'::text])))
);


--
-- Name: alembic_version alembic_version_pkc; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.alembic_version
    ADD CONSTRAINT alembic_version_pkc PRIMARY KEY (version_num);


--
-- Name: conversation conversation_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.conversation
    ADD CONSTRAINT conversation_pkey PRIMARY KEY (id);


--
-- Name: model_price model_price_model_effective_uq; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.model_price
    ADD CONSTRAINT model_price_model_effective_uq UNIQUE (model, effective_from);


--
-- Name: model_price model_price_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.model_price
    ADD CONSTRAINT model_price_pkey PRIMARY KEY (id);


--
-- Name: setting setting_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.setting
    ADD CONSTRAINT setting_pkey PRIMARY KEY (id);


--
-- Name: subtitle_embedding subtitle_embedding_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.subtitle_embedding
    ADD CONSTRAINT subtitle_embedding_pkey PRIMARY KEY (fact_id);


--
-- Name: turn turn_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.turn
    ADD CONSTRAINT turn_pkey PRIMARY KEY (id);


--
-- Name: turn turn_user_request_uq; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.turn
    ADD CONSTRAINT turn_user_request_uq UNIQUE (user_uid, request_id);


--
-- Name: visitor_limit_window visitor_limit_window_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.visitor_limit_window
    ADD CONSTRAINT visitor_limit_window_pkey PRIMARY KEY (key_kind, key);


--
-- Name: conversation_anime_recent_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX conversation_anime_recent_idx ON public.conversation USING btree (anime_id, last_turn_at DESC, id DESC);


--
-- Name: conversation_list_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX conversation_list_idx ON public.conversation USING btree (user_uid, anime_id, last_turn_at DESC, id DESC);


--
-- Name: conversation_recent_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX conversation_recent_idx ON public.conversation USING btree (last_turn_at DESC, id DESC);


--
-- Name: conversation_visitor_list_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX conversation_visitor_list_idx ON public.conversation USING btree (visitor_id, anime_id, last_turn_at DESC, id DESC) WHERE (visitor_id IS NOT NULL);


--
-- Name: subtitle_embedding_anime_episode_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX subtitle_embedding_anime_episode_idx ON public.subtitle_embedding USING btree (anime_id, episode);


--
-- Name: turn_anime_id_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX turn_anime_id_idx ON public.turn USING btree (anime_id, id DESC);


--
-- Name: turn_conversation_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX turn_conversation_idx ON public.turn USING btree (conversation_id, id DESC);


--
-- Name: turn_created_id_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX turn_created_id_idx ON public.turn USING btree (created_at, id);


--
-- Name: turn_result_id_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX turn_result_id_idx ON public.turn USING btree (result, id DESC);


--
-- Name: turn_user_created_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX turn_user_created_idx ON public.turn USING btree (user_uid, created_at DESC);


--
-- Name: turn_user_id_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX turn_user_id_idx ON public.turn USING btree (user_uid, id DESC);


--
-- Name: turn_user_streaming_uq; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX turn_user_streaming_uq ON public.turn USING btree (user_uid) WHERE (status = 'streaming'::text);


--
-- Name: turn_visitor_id_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX turn_visitor_id_idx ON public.turn USING btree (visitor_id, id DESC) WHERE (visitor_id IS NOT NULL);


--
-- Name: turn_visitor_request_uq; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX turn_visitor_request_uq ON public.turn USING btree (visitor_id, request_id) WHERE (visitor_id IS NOT NULL);


--
-- Name: turn_visitor_streaming_uq; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX turn_visitor_streaming_uq ON public.turn USING btree (visitor_id) WHERE ((status = 'streaming'::text) AND (visitor_id IS NOT NULL));


--
-- Name: visitor_limit_window_expires_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX visitor_limit_window_expires_idx ON public.visitor_limit_window USING btree (expires_at);


--
-- Name: turn turn_embedding_model_price_fk; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.turn
    ADD CONSTRAINT turn_embedding_model_price_fk FOREIGN KEY (embedding_model_price_id) REFERENCES public.model_price(id);


--
-- Name: turn turn_model_price_fk; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.turn
    ADD CONSTRAINT turn_model_price_fk FOREIGN KEY (model_price_id) REFERENCES public.model_price(id);


--
-- PostgreSQL database dump complete
--


