-- Módulo integration · F4 (SPEC-022 §2.1 E, LOTE-F4-01): alcance de claves por espacio, uso por hora, reintentos de webhook y reenvío.
-- Migración aditiva sobre V1_13. Los CHECK sobre filas previas (prefijo de clave, tipos de evento) van NOT VALID: no se reescribe lo
-- existente y toda fila nueva o modificada los cumple.

CREATE TABLE api_client_space (
    api_client_id uuid NOT NULL,
    space_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_api_client_space PRIMARY KEY (api_client_id, space_id),
    CONSTRAINT fk_api_client_space_client FOREIGN KEY (api_client_id) REFERENCES api_client (api_client_id) ON DELETE CASCADE,
    CONSTRAINT fk_api_client_space_space FOREIGN KEY (space_id) REFERENCES space (space_id)
);
CREATE INDEX ix_api_client_space_space ON api_client_space (space_id);

ALTER TABLE api_client
    ADD CONSTRAINT ck_api_client_prefix CHECK (key_prefix ~ '^spz_[a-z0-9]{8}$') NOT VALID,
    ADD CONSTRAINT ck_api_client_hash CHECK (octet_length(key_hash) = 32) NOT VALID,
    ADD CONSTRAINT ck_api_client_name CHECK (char_length(name) BETWEEN 1 AND 80) NOT VALID,
    ADD CONSTRAINT ck_api_client_quota_max CHECK (quota_per_minute <= 600) NOT VALID,
    ADD CONSTRAINT ck_api_client_revoked CHECK ((status = 'revoked') = (revoked_at IS NOT NULL)) NOT VALID,
    ADD CONSTRAINT uq_api_client_name UNIQUE (name);

-- Retención de 90 días [SUPUESTO] por la tarea purge existente.
CREATE TABLE api_client_usage_hour (
    api_client_id uuid NOT NULL,
    space_id uuid NOT NULL,
    hour timestamptz NOT NULL,
    requests integer NOT NULL DEFAULT 0,
    throttled integer NOT NULL DEFAULT 0,
    CONSTRAINT pk_api_client_usage_hour PRIMARY KEY (api_client_id, space_id, hour),
    CONSTRAINT fk_api_client_usage_hour_client FOREIGN KEY (api_client_id, space_id) REFERENCES api_client_space (api_client_id, space_id) ON DELETE CASCADE,
    CONSTRAINT ck_api_client_usage_hour_n CHECK (requests >= 0 AND throttled >= 0 AND throttled <= requests),
    CONSTRAINT ck_api_client_usage_hour_trunc CHECK (hour = date_trunc('hour', hour AT TIME ZONE 'America/Lima') AT TIME ZONE 'America/Lima')
);

ALTER TABLE webhook
    ADD COLUMN description text,
    ADD COLUMN consecutive_failures integer NOT NULL DEFAULT 0,
    ADD COLUMN secret_version smallint NOT NULL DEFAULT 1,
    ADD COLUMN updated_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN last_delivery_at timestamptz,
    ADD CONSTRAINT ck_webhook_event_types CHECK (
        cardinality(event_types) BETWEEN 1 AND 6
        AND event_types <@ ARRAY['alert.opened', 'alert.closed', 'report.ready', 'task_run.finished', 'node.status_changed', 'webhook.ping']
    ) NOT VALID,
    ADD CONSTRAINT ck_webhook_description CHECK (description IS NULL OR char_length(description) <= 200),
    ADD CONSTRAINT ck_webhook_url_len CHECK (char_length(url) <= 2048),
    ADD CONSTRAINT ck_webhook_failures CHECK (consecutive_failures >= 0),
    ADD CONSTRAINT uq_webhook_space_url UNIQUE (space_id, url);
CREATE INDEX ix_webhook_active_space ON webhook (space_id) WHERE status = 'active';

ALTER TABLE webhook_delivery
    ADD COLUMN last_error text,
    ADD COLUMN last_attempt_at timestamptz,
    ADD COLUMN redelivery_of uuid,
    ADD CONSTRAINT ck_webhook_delivery_error CHECK (
        last_error IS NULL OR last_error IN ('timeout', 'connection', 'http_status', 'blocked_destination', 'redirect', 'tls'));
-- redelivery_of va sin clave foránea a propósito: es la marca de reenvío y debe sobrevivir a la purga de la original. Anularla
-- (ON DELETE SET NULL) convertía dos reenvíos en dos originales del mismo event_id y el borrado fallaba para siempre.
-- El reenvío manual repite event_id (R18): la unicidad solo rige para la entrega original.
ALTER TABLE webhook_delivery DROP CONSTRAINT uq_webhook_delivery_event;
CREATE UNIQUE INDEX uq_webhook_delivery_event ON webhook_delivery (webhook_id, event_id) WHERE redelivery_of IS NULL;
CREATE INDEX ix_webhook_delivery_webhook ON webhook_delivery (webhook_id, created_at DESC);

ALTER TABLE webhook_delivery ADD CONSTRAINT uq_webhook_delivery_space_id UNIQUE (space_id, webhook_delivery_id);

CREATE TABLE webhook_delivery_attempt (
    space_id uuid NOT NULL,
    webhook_delivery_id uuid NOT NULL,
    attempt smallint NOT NULL,
    attempted_at timestamptz NOT NULL,
    status_code smallint,
    error text,
    duration_ms integer NOT NULL,
    CONSTRAINT pk_webhook_delivery_attempt PRIMARY KEY (space_id, webhook_delivery_id, attempt),
    CONSTRAINT fk_webhook_delivery_attempt_delivery FOREIGN KEY (space_id, webhook_delivery_id) REFERENCES webhook_delivery (space_id, webhook_delivery_id) ON DELETE CASCADE,
    CONSTRAINT ck_webhook_delivery_attempt_n CHECK (attempt BETWEEN 1 AND 4),
    CONSTRAINT ck_webhook_delivery_attempt_error CHECK (
        error IS NULL OR error IN ('timeout', 'connection', 'http_status', 'blocked_destination', 'redirect', 'tls')),
    CONSTRAINT ck_webhook_delivery_attempt_outcome CHECK ((status_code BETWEEN 200 AND 299) = (error IS NULL)),
    CONSTRAINT ck_webhook_delivery_attempt_ms CHECK (duration_ms >= 0)
);
