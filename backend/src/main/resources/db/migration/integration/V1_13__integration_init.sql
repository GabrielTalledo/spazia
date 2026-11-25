-- Módulo integration · data-model §3.11: webhook, webhook_delivery (outbox, D-16, SD-09), api_client (D-23) y la purga de entregas (§5).

CREATE TABLE webhook (
    webhook_id uuid NOT NULL,
    space_id uuid NOT NULL,
    url text NOT NULL,
    secret_ciphertext bytea NOT NULL,
    event_types text[] NOT NULL,
    status text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_webhook PRIMARY KEY (webhook_id),
    CONSTRAINT uq_webhook_space_id UNIQUE (space_id, webhook_id),
    CONSTRAINT fk_webhook_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT ck_webhook_url CHECK (url LIKE 'https://%'),
    CONSTRAINT ck_webhook_status CHECK (status IN ('active', 'paused', 'disabled'))
);

CREATE TABLE webhook_delivery (
    webhook_delivery_id uuid NOT NULL,
    space_id uuid NOT NULL,
    webhook_id uuid NOT NULL,
    event_id uuid NOT NULL,
    event_type text NOT NULL,
    payload jsonb NOT NULL,
    state text NOT NULL,
    attempts smallint NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL,
    last_status smallint,
    delivered_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_webhook_delivery PRIMARY KEY (webhook_delivery_id),
    CONSTRAINT fk_webhook_delivery_webhook FOREIGN KEY (space_id, webhook_id) REFERENCES webhook (space_id, webhook_id),
    CONSTRAINT uq_webhook_delivery_event UNIQUE (webhook_id, event_id),
    CONSTRAINT ck_webhook_delivery_state CHECK (state IN ('pending', 'retrying', 'delivered', 'dead')),
    CONSTRAINT ck_webhook_delivery_attempts CHECK (attempts BETWEEN 0 AND 4)
);
CREATE INDEX ix_webhook_delivery_due ON webhook_delivery (next_attempt_at) WHERE state IN ('pending', 'retrying');

CREATE TABLE api_client (
    api_client_id uuid NOT NULL,
    name text NOT NULL,
    owner_id uuid NOT NULL,
    key_prefix text NOT NULL,
    key_hash bytea NOT NULL,
    scopes text[] NOT NULL,
    quota_per_minute integer NOT NULL,
    status text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    last_used_at timestamptz,
    revoked_at timestamptz,
    CONSTRAINT pk_api_client PRIMARY KEY (api_client_id),
    CONSTRAINT fk_api_client_owner FOREIGN KEY (owner_id) REFERENCES app_user (app_user_id),
    CONSTRAINT uq_api_client_prefix UNIQUE (key_prefix),
    CONSTRAINT ck_api_client_scopes CHECK (scopes <@ ARRAY['space:read', 'aggregates:read']),
    CONSTRAINT ck_api_client_quota CHECK (quota_per_minute > 0),
    CONSTRAINT ck_api_client_status CHECK (status IN ('active', 'revoked'))
);

-- Purga por lotes: entregas terminadas (delivered, dead) con más de 30 días (data-model §5 [SUPUESTO]).
CREATE PROCEDURE purge_webhook_delivery(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM webhook_delivery
         WHERE ctid IN (SELECT ctid FROM webhook_delivery
                         WHERE state IN ('delivered', 'dead') AND created_at < now() - interval '30 days'
                         LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;
SELECT spazia_schedule('spazia_purge_webhook_delivery', '17 * * * *', 'CALL public.purge_webhook_delivery()');
