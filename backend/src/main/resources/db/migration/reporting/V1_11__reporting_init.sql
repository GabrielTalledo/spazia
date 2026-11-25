-- Módulo reporting · data-model §3.9: report, indicator_day y la purga de informes (§5).

CREATE TABLE report (
    report_id uuid NOT NULL,
    space_id uuid NOT NULL,
    kind text NOT NULL,
    period_start date NOT NULL,
    period_end date NOT NULL,
    format text NOT NULL,
    status text NOT NULL,
    object_key text,
    origin_kind text NOT NULL,
    origin_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    CONSTRAINT pk_report PRIMARY KEY (report_id),
    CONSTRAINT fk_report_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT ck_report_kind CHECK (kind IN ('weekly', 'monthly', 'custom', 'bulletin')),
    CONSTRAINT ck_report_period CHECK (period_start <= period_end),
    CONSTRAINT ck_report_format CHECK (format IN ('pdf', 'csv')),
    CONSTRAINT ck_report_status CHECK (status IN ('queued', 'running', 'ready', 'failed')),
    CONSTRAINT ck_report_origin CHECK (origin_kind IN ('user', 'task'))
);
CREATE INDEX ix_report_space ON report (space_id, created_at DESC);

CREATE TABLE indicator_day (
    space_id uuid NOT NULL,
    indicator_code text NOT NULL,
    day date NOT NULL,
    value double precision,
    completeness real NOT NULL,
    computed_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_indicator_day PRIMARY KEY (space_id, indicator_code, day),
    CONSTRAINT fk_indicator_day_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT ck_indicator_day_code CHECK (indicator_code ~ '^IND-[0-9]{2,3}$'),
    CONSTRAINT ck_indicator_day_completeness CHECK (completeness BETWEEN 0 AND 1)
);

-- Purga por lotes: informes con más de 2 años (data-model §5 [SUPUESTO]); el archivo de S3 sigue la misma regla desde la tarea de purga del nodo de aplicación.
CREATE PROCEDURE purge_report(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM report
         WHERE ctid IN (SELECT ctid FROM report WHERE created_at < now() - interval '2 years' LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;
SELECT spazia_schedule('spazia_purge_report', '16 * * * *', 'CALL public.purge_report()');
