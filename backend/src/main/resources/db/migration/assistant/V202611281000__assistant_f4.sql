-- Módulo assistant · F4 (SPEC-019 §2.3, LOTE-F4-01): configuración, cuotas, presupuestos, barreras y caché del asistente y de SPEC-020.
-- Solo metadatos: ningún texto de pregunta o respuesta entra en estas tablas (D-10, LLM02). Migración aditiva sobre V1_14.

CREATE TABLE ai_settings (
    ai_settings_id smallint NOT NULL,
    user_daily_questions smallint NOT NULL DEFAULT 5,
    operator_daily_questions integer NOT NULL DEFAULT 50,
    admin_daily_questions integer NOT NULL DEFAULT 100,
    operator_daily_budget_usd numeric(8, 4) NOT NULL DEFAULT 0.20,
    operator_monthly_budget_usd numeric(8, 4) NOT NULL DEFAULT 3.00,
    admin_daily_budget_usd numeric(8, 4) NOT NULL DEFAULT 0.50,
    admin_monthly_budget_usd numeric(8, 4) NOT NULL DEFAULT 5.00,
    platform_monthly_budget_usd numeric(8, 4) NOT NULL DEFAULT 10.00,
    space_monthly_cap_usd numeric(8, 4) NOT NULL DEFAULT 0.70,
    alert_threshold_pct smallint NOT NULL DEFAULT 80,
    max_cost_per_question_usd numeric(8, 4) NOT NULL DEFAULT 0.0100,
    max_input_tokens_per_call integer NOT NULL DEFAULT 20000,
    max_output_tokens_per_call integer NOT NULL DEFAULT 600,
    max_tokens_per_conversation integer NOT NULL DEFAULT 60000,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid,
    CONSTRAINT pk_ai_settings PRIMARY KEY (ai_settings_id),
    CONSTRAINT fk_ai_settings_updated_by FOREIGN KEY (updated_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_ai_settings_single CHECK (ai_settings_id = 1),
    CONSTRAINT ck_ai_settings_user_daily CHECK (user_daily_questions BETWEEN 3 AND 10),
    CONSTRAINT ck_ai_settings_operator_daily CHECK (operator_daily_questions > 0),
    CONSTRAINT ck_ai_settings_admin_daily CHECK (admin_daily_questions > 0),
    CONSTRAINT ck_ai_settings_amounts CHECK (
        operator_daily_budget_usd >= 0 AND operator_monthly_budget_usd >= 0 AND admin_daily_budget_usd >= 0
        AND admin_monthly_budget_usd >= 0 AND platform_monthly_budget_usd >= 0 AND space_monthly_cap_usd >= 0
        AND max_cost_per_question_usd >= 0),
    CONSTRAINT ck_ai_settings_threshold CHECK (alert_threshold_pct BETWEEN 50 AND 95),
    CONSTRAINT ck_ai_settings_input_tokens CHECK (max_input_tokens_per_call BETWEEN 1000 AND 90000),
    CONSTRAINT ck_ai_settings_output_tokens CHECK (max_output_tokens_per_call BETWEEN 100 AND 2000),
    CONSTRAINT ck_ai_settings_conversation_tokens CHECK (max_tokens_per_conversation BETWEEN 5000 AND 99000)
);
INSERT INTO ai_settings (ai_settings_id) VALUES (1);

CREATE TABLE ai_question (
    ai_question_id uuid NOT NULL,
    feature text NOT NULL,
    app_user_id uuid,
    role text,
    space_id uuid NOT NULL,
    ai_conversation_id uuid,
    status text NOT NULL,
    reserved_usd numeric(10, 6) NOT NULL,
    cost_usd numeric(10, 6),
    steps smallint NOT NULL DEFAULT 0,
    tool_calls smallint NOT NULL DEFAULT 0,
    tools text[] NOT NULL DEFAULT '{}',
    omitted_figures smallint NOT NULL DEFAULT 0,
    block_layer text,
    refusal text,
    latency_ms integer,
    model text,
    prompt_version text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    CONSTRAINT pk_ai_question PRIMARY KEY (ai_question_id),
    CONSTRAINT fk_ai_question_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id) ON DELETE SET NULL,
    CONSTRAINT fk_ai_question_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_ai_question_conversation FOREIGN KEY (ai_conversation_id) REFERENCES ai_conversation (ai_conversation_id) ON DELETE SET NULL,
    CONSTRAINT ck_ai_question_feature CHECK (feature IN ('assistant', 'report_summary', 'daily_ops')),
    CONSTRAINT ck_ai_question_role CHECK (role IS NULL OR role IN ('user', 'operator', 'admin')),
    CONSTRAINT ck_ai_question_status CHECK (status IN ('reserved', 'answered', 'refused', 'failed', 'released')),
    CONSTRAINT ck_ai_question_reserved CHECK (reserved_usd >= 0),
    CONSTRAINT ck_ai_question_cost CHECK (cost_usd IS NULL OR cost_usd >= 0),
    CONSTRAINT ck_ai_question_steps CHECK (steps BETWEEN 0 AND 3),
    CONSTRAINT ck_ai_question_tool_calls CHECK (tool_calls BETWEEN 0 AND 12),
    CONSTRAINT ck_ai_question_block_layer CHECK (block_layer IS NULL OR block_layer IN ('prefilter', 'intent', 'authorization', 'output')),
    CONSTRAINT ck_ai_question_refusal CHECK (refusal IS NULL OR refusal IN ('out_of_scope', 'unsafe', 'unauthorized')),
    CONSTRAINT ck_ai_question_owner CHECK (feature = 'daily_ops' OR app_user_id IS NOT NULL OR status <> 'reserved')
);
CREATE INDEX ix_ai_question_space ON ai_question (space_id, created_at);
CREATE INDEX ix_ai_question_user ON ai_question (app_user_id, created_at DESC);
-- Barredor de reservas huérfanas (más de 5 min en reserved).
CREATE INDEX ix_ai_question_reserved ON ai_question (created_at) WHERE status = 'reserved';
CREATE INDEX brin_ai_question_created ON ai_question USING brin (created_at);

ALTER TABLE ai_call
    ADD COLUMN ai_question_id uuid,
    ADD COLUMN feature text NOT NULL DEFAULT 'assistant',
    ADD COLUMN step smallint,
    ADD COLUMN cache_read_tokens integer,
    ADD COLUMN cache_write_tokens integer,
    ADD COLUMN prompt_version text,
    ADD COLUMN error_code text,
    ALTER COLUMN app_user_id DROP NOT NULL,
    ALTER COLUMN result_id DROP NOT NULL,
    ADD CONSTRAINT fk_ai_call_question FOREIGN KEY (ai_question_id) REFERENCES ai_question (ai_question_id) ON DELETE CASCADE,
    ADD CONSTRAINT ck_ai_call_feature CHECK (feature IN ('assistant', 'report_summary', 'daily_ops'));
CREATE INDEX ix_ai_call_question ON ai_call (ai_question_id);

ALTER TABLE ai_conversation
    ALTER COLUMN space_id DROP NOT NULL,
    ADD COLUMN tokens_used integer NOT NULL DEFAULT 0;

CREATE TABLE ai_tool_result (
    result_id text NOT NULL,
    app_user_id uuid NOT NULL,
    ai_conversation_id uuid,
    ai_question_id uuid,
    tool text NOT NULL,
    space_ids uuid[] NOT NULL,
    data jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    CONSTRAINT pk_ai_tool_result PRIMARY KEY (result_id),
    CONSTRAINT fk_ai_tool_result_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id) ON DELETE CASCADE,
    CONSTRAINT fk_ai_tool_result_conversation FOREIGN KEY (ai_conversation_id) REFERENCES ai_conversation (ai_conversation_id) ON DELETE CASCADE,
    CONSTRAINT fk_ai_tool_result_question FOREIGN KEY (ai_question_id) REFERENCES ai_question (ai_question_id) ON DELETE SET NULL,
    CONSTRAINT ck_ai_tool_result_id CHECK (result_id ~ '^r_[0-9a-z]{6,32}$')
);
CREATE INDEX ix_ai_tool_result_conversation ON ai_tool_result (ai_conversation_id);
CREATE INDEX ix_ai_tool_result_expiry ON ai_tool_result (expires_at);

-- Sin FK a la conversación: la cuota sobrevive a su borrado (X-22).
CREATE TABLE ai_user_quota (
    app_user_id uuid NOT NULL,
    period text NOT NULL,
    period_start date NOT NULL,
    questions integer NOT NULL DEFAULT 0,
    committed_usd numeric(10, 6) NOT NULL DEFAULT 0,
    reserved_usd numeric(10, 6) NOT NULL DEFAULT 0,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_ai_user_quota PRIMARY KEY (app_user_id, period, period_start),
    CONSTRAINT fk_ai_user_quota_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id) ON DELETE CASCADE,
    CONSTRAINT ck_ai_user_quota_period CHECK (period IN ('day', 'month')),
    CONSTRAINT ck_ai_user_quota_amounts CHECK (questions >= 0 AND committed_usd >= 0 AND reserved_usd >= 0)
);

CREATE TABLE ai_space_budget (
    space_id uuid NOT NULL,
    month date NOT NULL,
    cap_usd numeric(8, 4) NOT NULL,
    committed_usd numeric(10, 6) NOT NULL DEFAULT 0,
    reserved_usd numeric(10, 6) NOT NULL DEFAULT 0,
    alerted_at timestamptz,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_ai_space_budget PRIMARY KEY (space_id, month),
    CONSTRAINT fk_ai_space_budget_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT ck_ai_space_budget_month CHECK (extract(day FROM month) = 1),
    CONSTRAINT ck_ai_space_budget_amounts CHECK (cap_usd >= 0 AND committed_usd >= 0 AND reserved_usd >= 0)
);

CREATE TABLE ai_space_cap (
    space_id uuid NOT NULL,
    cap_usd numeric(8, 4) NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid,
    CONSTRAINT pk_ai_space_cap PRIMARY KEY (space_id),
    CONSTRAINT fk_ai_space_cap_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_ai_space_cap_user FOREIGN KEY (updated_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_ai_space_cap_range CHECK (cap_usd BETWEEN 0 AND 50)
);

-- Tabla global de la plataforma (sin space_id): un tope y un consumo por mes.
CREATE TABLE ai_platform_budget (
    month date NOT NULL,
    cap_usd numeric(8, 4) NOT NULL,
    committed_usd numeric(10, 6) NOT NULL DEFAULT 0,
    reserved_usd numeric(10, 6) NOT NULL DEFAULT 0,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_ai_platform_budget PRIMARY KEY (month),
    CONSTRAINT ck_ai_platform_budget_month CHECK (extract(day FROM month) = 1),
    CONSTRAINT ck_ai_platform_budget_amounts CHECK (cap_usd >= 0 AND committed_usd >= 0 AND reserved_usd >= 0)
);

CREATE TABLE ai_block_event (
    ai_block_event_id uuid NOT NULL,
    ts timestamptz NOT NULL DEFAULT now(),
    feature text NOT NULL,
    layer text NOT NULL,
    reason_code text NOT NULL,
    role text,
    app_user_id uuid,
    space_id uuid,
    ai_question_id uuid,
    CONSTRAINT pk_ai_block_event PRIMARY KEY (ai_block_event_id),
    CONSTRAINT fk_ai_block_event_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id) ON DELETE SET NULL,
    CONSTRAINT fk_ai_block_event_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_ai_block_event_question FOREIGN KEY (ai_question_id) REFERENCES ai_question (ai_question_id) ON DELETE SET NULL,
    CONSTRAINT ck_ai_block_event_feature CHECK (feature IN ('assistant', 'report_summary', 'daily_ops')),
    CONSTRAINT ck_ai_block_event_layer CHECK (layer IN ('prefilter', 'intent', 'authorization', 'output')),
    CONSTRAINT ck_ai_block_event_reason CHECK (reason_code ~ '^[a-z][a-z0-9_]{2,63}$')
);
CREATE INDEX ix_ai_block_event_ts ON ai_block_event (ts DESC);
CREATE INDEX ix_ai_block_event_layer ON ai_block_event (layer, ts DESC);

-- Caché de narraciones (SPEC-020): clave sha256(feature | model | prompt_version | content_hash).
CREATE TABLE ai_response_cache (
    cache_key text NOT NULL,
    feature text NOT NULL,
    model text NOT NULL,
    prompt_version text NOT NULL,
    content jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    CONSTRAINT pk_ai_response_cache PRIMARY KEY (cache_key),
    CONSTRAINT ck_ai_response_cache_key CHECK (cache_key ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_ai_response_cache_feature CHECK (feature IN ('report_summary', 'daily_ops'))
);

-- Purgas por lotes: ai_question y ai_block_event a los 90 días (ai_call cae en cascada con ai_question), resultados y caché por
-- expires_at, cuotas con period_start anterior a hoy menos 400 días.
CREATE PROCEDURE purge_ai_question(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM ai_question
         WHERE ctid IN (SELECT ctid FROM ai_question WHERE created_at < now() - interval '90 days' LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;

CREATE PROCEDURE purge_ai_tool_result(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM ai_tool_result
         WHERE ctid IN (SELECT ctid FROM ai_tool_result WHERE expires_at < now() LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;

CREATE PROCEDURE purge_ai_block_event(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM ai_block_event
         WHERE ctid IN (SELECT ctid FROM ai_block_event WHERE ts < now() - interval '90 days' LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;

CREATE PROCEDURE purge_ai_response_cache(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM ai_response_cache
         WHERE ctid IN (SELECT ctid FROM ai_response_cache WHERE expires_at < now() LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;

CREATE PROCEDURE purge_ai_user_quota(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM ai_user_quota
         WHERE ctid IN (SELECT ctid FROM ai_user_quota WHERE period_start < current_date - 400 LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;

-- spazia_schedule ya no existe (V1_15): se agenda con la misma guarda, solo si pg_cron está instalado (minutos 20 a 24).
DO $$
BEGIN
    IF to_regnamespace('cron') IS NOT NULL THEN
        PERFORM cron.schedule('spazia_purge_ai_question', '20 * * * *', 'CALL public.purge_ai_question()');
        PERFORM cron.schedule('spazia_purge_ai_tool_result', '21 * * * *', 'CALL public.purge_ai_tool_result()');
        PERFORM cron.schedule('spazia_purge_ai_block_event', '22 * * * *', 'CALL public.purge_ai_block_event()');
        PERFORM cron.schedule('spazia_purge_ai_response_cache', '23 * * * *', 'CALL public.purge_ai_response_cache()');
        PERFORM cron.schedule('spazia_purge_ai_user_quota', '24 * * * *', 'CALL public.purge_ai_user_quota()');
    END IF;
END
$$;
