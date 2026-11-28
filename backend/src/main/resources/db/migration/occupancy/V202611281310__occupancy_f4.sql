-- Módulo occupancy · F4 (SPEC-024 §2.1 E, LOTE-F4-01): campañas de validación del conteo, calidad diaria y deriva.
-- auto_counts guarda {zona: {mean, samples, ok_ratio}}, nunca muestras crudas con imagen.

CREATE TABLE validation_campaign (
    campaign_id uuid NOT NULL,
    space_id uuid NOT NULL,
    node_id uuid NOT NULL,
    name text NOT NULL,
    state text NOT NULL DEFAULT 'planned',
    model_version_id uuid,
    zones_version integer NOT NULL,
    every_s smallint NOT NULL DEFAULT 15,
    created_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_validation_campaign PRIMARY KEY (campaign_id),
    CONSTRAINT uq_validation_campaign_space_id UNIQUE (space_id, campaign_id),
    CONSTRAINT fk_validation_campaign_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_validation_campaign_node FOREIGN KEY (node_id) REFERENCES node (node_id),
    CONSTRAINT fk_validation_campaign_model FOREIGN KEY (model_version_id) REFERENCES model_version (model_version_id),
    CONSTRAINT fk_validation_campaign_user FOREIGN KEY (created_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_validation_campaign_state CHECK (state IN ('planned', 'running', 'completed', 'cancelled')),
    CONSTRAINT ck_validation_campaign_every CHECK (every_s BETWEEN 5 AND 60)
);
-- Una campaña abierta por nodo.
CREATE UNIQUE INDEX uq_validation_campaign_open ON validation_campaign (node_id) WHERE state IN ('planned', 'running');
CREATE INDEX ix_validation_campaign_space ON validation_campaign (space_id, created_at DESC);

CREATE TABLE validation_session (
    session_id uuid NOT NULL,
    space_id uuid NOT NULL,
    campaign_id uuid NOT NULL,
    starts_at timestamptz NOT NULL,
    duration_s integer NOT NULL,
    state text NOT NULL DEFAULT 'scheduled',
    command_id uuid,
    auto_counts jsonb,
    manual_counts jsonb,
    mae numeric(8, 3),
    mape numeric(8, 4),
    coverage numeric(5, 4),
    manual_by uuid,
    manual_at timestamptz,
    CONSTRAINT pk_validation_session PRIMARY KEY (session_id),
    CONSTRAINT fk_validation_session_campaign FOREIGN KEY (space_id, campaign_id) REFERENCES validation_campaign (space_id, campaign_id) ON DELETE CASCADE,
    CONSTRAINT fk_validation_session_command FOREIGN KEY (command_id) REFERENCES command (command_id),
    CONSTRAINT fk_validation_session_manual_by FOREIGN KEY (manual_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_validation_session_duration CHECK (duration_s BETWEEN 60 AND 3600),
    CONSTRAINT ck_validation_session_state CHECK (state IN ('scheduled', 'sent', 'captured', 'failed', 'expired')),
    CONSTRAINT ck_validation_session_manual CHECK ((manual_counts IS NULL) = (manual_at IS NULL)),
    CONSTRAINT ck_validation_session_auto_type CHECK (auto_counts IS NULL OR jsonb_typeof(auto_counts) = 'object'),
    CONSTRAINT ck_validation_session_auto_size CHECK (octet_length(coalesce(auto_counts::text, '')) <= 65536)
);
CREATE INDEX ix_validation_session_campaign ON validation_session (campaign_id);
CREATE INDEX ix_validation_session_due ON validation_session (starts_at) WHERE state = 'scheduled';

-- Calidad del conteo por zona y día; la clave lleva space_id y zone_id (decisión del orquestador), node_id es dato.
CREATE TABLE count_quality_day (
    space_id uuid NOT NULL,
    zone_id uuid NOT NULL,
    day date NOT NULL,
    node_id uuid NOT NULL,
    samples integer NOT NULL,
    expected_samples integer NOT NULL,
    ok integer NOT NULL,
    low_confidence integer NOT NULL,
    degraded_light integer NOT NULL,
    skipped integer NOT NULL,
    fallback integer NOT NULL,
    error integer NOT NULL,
    mean_confidence numeric(4, 3),
    drift_suspected boolean NOT NULL DEFAULT false,
    CONSTRAINT pk_count_quality_day PRIMARY KEY (space_id, zone_id, day),
    CONSTRAINT fk_count_quality_day_zone FOREIGN KEY (space_id, zone_id) REFERENCES zone (space_id, zone_id),
    CONSTRAINT fk_count_quality_day_node FOREIGN KEY (node_id) REFERENCES node (node_id),
    CONSTRAINT ck_count_quality_day_nonneg CHECK (
        samples >= 0 AND expected_samples >= 0 AND ok >= 0 AND low_confidence >= 0 AND degraded_light >= 0
        AND skipped >= 0 AND fallback >= 0 AND error >= 0),
    CONSTRAINT ck_count_quality_day_samples CHECK (samples <= expected_samples * 2)
);
-- Consulta de getCountQuality por nodo y rango de días.
CREATE INDEX ix_count_quality_day_node ON count_quality_day (node_id, day);
