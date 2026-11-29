-- Módulo reporting · F5 (SPEC-028 §2.3 y SPEC-030 §2.4, LOTE-F5-01): anomalías persistidas, caché del pronóstico oficial del
-- IUV y conjuntos de datos abiertos (ADR-0029). Migración aditiva. Los datos abiertos no copian filas: se calculan de los
-- agregados horarios vigentes con supresión de celdas pequeñas (k_min de 5 o más).

-- reference nulo = la regla no usa valor de referencia (no cero, INV-03).
CREATE TABLE anomaly (
    anomaly_id uuid NOT NULL,
    space_id uuid NOT NULL,
    variable_code text NOT NULL,
    rule text NOT NULL,
    started_at timestamptz NOT NULL,
    ended_at timestamptz NOT NULL,
    minutes integer NOT NULL,
    observed numeric(10, 3) NOT NULL,
    reference numeric(10, 3),
    threshold numeric(10, 3) NOT NULL,
    baseline_days smallint,
    detected_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_anomaly PRIMARY KEY (anomaly_id),
    -- Idempotencia de la tarea anomaly_scan: repetir la ventana no duplica.
    CONSTRAINT uq_anomaly_window UNIQUE (space_id, variable_code, rule, started_at),
    CONSTRAINT fk_anomaly_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_anomaly_variable FOREIGN KEY (variable_code) REFERENCES variable_catalog (code),
    CONSTRAINT ck_anomaly_rule CHECK (rule IN ('impossible_value', 'abrupt_jump', 'hour_of_week_deviation')),
    CONSTRAINT ck_anomaly_period CHECK (ended_at >= started_at),
    CONSTRAINT ck_anomaly_minutes CHECK (minutes >= 1),
    CONSTRAINT ck_anomaly_baseline CHECK (baseline_days IS NULL OR baseline_days >= 1)
);
-- Consulta: getSpaceAnomalies y reporting.api.Anomalies (espacio y rango, más recientes primero).
CREATE INDEX ix_anomaly_space_time ON anomaly (space_id, started_at DESC);

CREATE TABLE official_uvi_forecast (
    space_id uuid NOT NULL,
    forecast_for date NOT NULL,
    hour smallint NOT NULL,
    uv_index numeric(4, 1) NOT NULL,
    source text NOT NULL,
    source_kind text NOT NULL,
    fetched_at timestamptz NOT NULL,
    CONSTRAINT pk_official_uvi_forecast PRIMARY KEY (space_id, forecast_for, hour),
    CONSTRAINT fk_official_uvi_forecast_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT ck_official_uvi_forecast_hour CHECK (hour BETWEEN 0 AND 23),
    CONSTRAINT ck_official_uvi_forecast_value CHECK (uv_index BETWEEN 0 AND 20),
    CONSTRAINT ck_official_uvi_forecast_source CHECK (char_length(source) BETWEEN 1 AND 80),
    CONSTRAINT ck_official_uvi_forecast_kind CHECK (source_kind IN ('official', 'fallback'))
);

CREATE TABLE open_dataset (
    dataset_id uuid NOT NULL,
    slug text NOT NULL,
    title text NOT NULL,
    description text,
    kind text NOT NULL,
    granularity text NOT NULL,
    variables text[] NOT NULL DEFAULT '{}',
    k_min smallint NOT NULL DEFAULT 5,
    license text NOT NULL DEFAULT 'CC-BY-4.0',
    period_from date NOT NULL,
    period_to date,
    status text NOT NULL DEFAULT 'draft',
    published_at timestamptz,
    published_by uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_open_dataset PRIMARY KEY (dataset_id),
    CONSTRAINT uq_open_dataset_slug UNIQUE (slug),
    CONSTRAINT fk_open_dataset_published_by FOREIGN KEY (published_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_open_dataset_slug CHECK (slug ~ '^[a-z0-9-]{3,60}$'),
    CONSTRAINT ck_open_dataset_title CHECK (char_length(title) BETWEEN 1 AND 120),
    CONSTRAINT ck_open_dataset_description CHECK (description IS NULL OR char_length(description) <= 1000),
    CONSTRAINT ck_open_dataset_kind CHECK (kind IN ('environment', 'occupancy')),
    CONSTRAINT ck_open_dataset_granularity CHECK (granularity IN ('hour', 'day')),
    CONSTRAINT ck_open_dataset_k_min CHECK (k_min >= 5),
    CONSTRAINT ck_open_dataset_license CHECK (license = 'CC-BY-4.0'),
    CONSTRAINT ck_open_dataset_period CHECK (period_to IS NULL OR period_to >= period_from),
    CONSTRAINT ck_open_dataset_status CHECK (status IN ('draft', 'published', 'withdrawn')),
    CONSTRAINT ck_open_dataset_published CHECK (status <> 'published' OR published_at IS NOT NULL)
);
-- Consulta: catálogo público (solo publicados).
CREATE INDEX ix_open_dataset_published ON open_dataset (published_at DESC) WHERE status = 'published';

CREATE TABLE open_dataset_space (
    dataset_id uuid NOT NULL,
    space_id uuid NOT NULL,
    CONSTRAINT pk_open_dataset_space PRIMARY KEY (dataset_id, space_id),
    CONSTRAINT fk_open_dataset_space_dataset FOREIGN KEY (dataset_id) REFERENCES open_dataset (dataset_id) ON DELETE CASCADE,
    CONSTRAINT fk_open_dataset_space_space FOREIGN KEY (space_id) REFERENCES space (space_id)
);
CREATE INDEX ix_open_dataset_space_space ON open_dataset_space (space_id);

-- Retención [SUPUESTO de SPEC-028]: anomalías 400 días; caché del pronóstico 30 días. Por lotes, como las demás purgas.
CREATE PROCEDURE purge_anomaly(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM anomaly
         WHERE ctid IN (SELECT ctid FROM anomaly WHERE started_at < now() - interval '400 days' LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;

CREATE PROCEDURE purge_official_uvi_forecast(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM official_uvi_forecast
         WHERE ctid IN (SELECT ctid FROM official_uvi_forecast WHERE forecast_for < current_date - 30 LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;

DO $$
BEGIN
    IF to_regnamespace('cron') IS NOT NULL THEN
        PERFORM cron.schedule('spazia_purge_anomaly', '26 * * * *', 'CALL public.purge_anomaly()');
        PERFORM cron.schedule('spazia_purge_official_uvi_forecast', '27 * * * *', 'CALL public.purge_official_uvi_forecast()');
    END IF;
END
$$;
