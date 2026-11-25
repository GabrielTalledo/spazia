-- Módulo assistant · data-model §3.13: ai_call, ai_conversation, ai_message y las purgas del asistente (§5).
-- ai_call guarda solo metadatos, sin el texto (D-10); los mensajes caen en cascada con su conversación.

CREATE TABLE ai_call (
    ai_call_id uuid NOT NULL,
    app_user_id uuid NOT NULL,
    space_id uuid NOT NULL,
    ai_conversation_id uuid,
    ts timestamptz NOT NULL,
    status text NOT NULL,
    model text NOT NULL,
    reserved_cost_usd numeric(10, 6) NOT NULL,
    cost_usd numeric(10, 6),
    tokens_in integer,
    tokens_out integer,
    latency_ms integer,
    result_id uuid NOT NULL,
    CONSTRAINT pk_ai_call PRIMARY KEY (ai_call_id),
    CONSTRAINT fk_ai_call_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id),
    CONSTRAINT fk_ai_call_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT uq_ai_call_result UNIQUE (result_id),
    CONSTRAINT ck_ai_call_status CHECK (status IN ('reserved', 'succeeded', 'failed', 'refused')),
    CONSTRAINT ck_ai_call_cost CHECK (reserved_cost_usd >= 0 AND (cost_usd IS NULL OR cost_usd >= 0))
);
CREATE INDEX ix_ai_call_user ON ai_call (app_user_id, ts DESC);
CREATE INDEX ix_ai_call_budget ON ai_call (space_id, ts) INCLUDE (reserved_cost_usd, cost_usd);
CREATE INDEX brin_ai_call_ts ON ai_call USING brin (ts);

CREATE TABLE ai_conversation (
    ai_conversation_id uuid NOT NULL,
    app_user_id uuid NOT NULL,
    space_id uuid NOT NULL,
    title text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    CONSTRAINT pk_ai_conversation PRIMARY KEY (ai_conversation_id),
    CONSTRAINT fk_ai_conversation_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id),
    CONSTRAINT fk_ai_conversation_space FOREIGN KEY (space_id) REFERENCES space (space_id)
);
CREATE INDEX ix_ai_conversation_user ON ai_conversation (app_user_id, updated_at DESC);

CREATE TABLE ai_message (
    ai_message_id uuid NOT NULL,
    ai_conversation_id uuid NOT NULL,
    role text NOT NULL,
    content text NOT NULL,
    ai_call_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_ai_message PRIMARY KEY (ai_message_id),
    CONSTRAINT fk_ai_message_conversation FOREIGN KEY (ai_conversation_id) REFERENCES ai_conversation (ai_conversation_id) ON DELETE CASCADE,
    CONSTRAINT ck_ai_message_role CHECK (role IN ('user', 'assistant', 'tool'))
);
CREATE INDEX ix_ai_message_conversation ON ai_message (ai_conversation_id, created_at);

-- Purgas por lotes (data-model §5): ai_call a los 90 días por ts; ai_conversation al vencer expires_at (30 días ⟦por confirmar⟧).
CREATE PROCEDURE purge_ai_call(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM ai_call
         WHERE ctid IN (SELECT ctid FROM ai_call WHERE ts < now() - interval '90 days' LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;

CREATE PROCEDURE purge_ai_conversation(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM ai_conversation
         WHERE ctid IN (SELECT ctid FROM ai_conversation WHERE expires_at < now() LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;
SELECT spazia_schedule('spazia_purge_ai_call', '18 * * * *', 'CALL public.purge_ai_call()');
SELECT spazia_schedule('spazia_purge_ai_conversation', '19 * * * *', 'CALL public.purge_ai_conversation()');
