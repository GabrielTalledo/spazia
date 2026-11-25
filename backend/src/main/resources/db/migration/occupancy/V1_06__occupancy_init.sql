-- Módulo occupancy · data-model §3.4: occupancy_count (mensual), occupancy_hour (anual) y occupancy_day.
-- El conteo nulo significa «sin dato» y solo se admite con calidad skipped o error (INV-03, SPEC-001 R13).

CREATE TABLE occupancy_count (
    space_id uuid NOT NULL,
    zone_id uuid NOT NULL,
    ts timestamptz NOT NULL,
    count smallint,
    count_low smallint,
    count_high smallint,
    quality text NOT NULL,
    skip_reason text,
    model_version_id uuid,
    config_version integer NOT NULL,
    zone_version integer NOT NULL,
    node_id uuid NOT NULL,
    msg_id uuid NOT NULL,
    ts_skewed boolean NOT NULL DEFAULT false,
    ingested_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_occupancy_count PRIMARY KEY (space_id, zone_id, ts),
    CONSTRAINT fk_occupancy_count_zone FOREIGN KEY (space_id, zone_id) REFERENCES zone (space_id, zone_id),
    CONSTRAINT fk_occupancy_count_model FOREIGN KEY (model_version_id) REFERENCES model_version (model_version_id),
    CONSTRAINT ck_occupancy_count_quality CHECK (quality IN ('ok', 'low_confidence', 'degraded_light', 'skipped', 'fallback', 'error')),
    CONSTRAINT ck_occupancy_count_null CHECK ((count IS NULL) = (quality IN ('skipped', 'error'))),
    CONSTRAINT ck_occupancy_count_interval CHECK (count IS NOT NULL OR (count_low IS NULL AND count_high IS NULL)),
    CONSTRAINT ck_occupancy_count_skip_reason CHECK (skip_reason IS NULL OR quality IN ('skipped', 'error')),
    CONSTRAINT ck_occupancy_count_range CHECK (count IS NULL OR count >= 0)
) PARTITION BY RANGE (ts);

CREATE TABLE occupancy_hour (
    space_id uuid NOT NULL,
    zone_id uuid NOT NULL,
    hour timestamptz NOT NULL,
    mean real,
    max smallint,
    n_valid smallint NOT NULL,
    n_expected smallint NOT NULL,
    computed_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_occupancy_hour PRIMARY KEY (space_id, zone_id, hour),
    CONSTRAINT fk_occupancy_hour_zone FOREIGN KEY (space_id, zone_id) REFERENCES zone (space_id, zone_id),
    CONSTRAINT ck_occupancy_hour_n CHECK (n_valid >= 0 AND n_expected >= 0 AND ((n_valid = 0) = (mean IS NULL AND max IS NULL)))
) PARTITION BY RANGE (hour);

CREATE TABLE occupancy_day (
    space_id uuid NOT NULL,
    zone_id uuid NOT NULL,
    day date NOT NULL,
    mean real,
    max smallint,
    peak_hour smallint,
    n_valid integer NOT NULL,
    n_expected integer NOT NULL,
    computed_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_occupancy_day PRIMARY KEY (space_id, zone_id, day),
    CONSTRAINT fk_occupancy_day_zone FOREIGN KEY (space_id, zone_id) REFERENCES zone (space_id, zone_id),
    CONSTRAINT ck_occupancy_day_n CHECK (n_valid >= 0 AND n_expected >= 0 AND ((n_valid = 0) = (mean IS NULL AND max IS NULL))),
    CONSTRAINT ck_occupancy_day_peak_hour CHECK (peak_hour IS NULL OR peak_hour BETWEEN 0 AND 23)
);

SELECT partman.create_parent(
    p_parent_table := 'public.occupancy_count', p_control := 'ts', p_interval := '1 month', p_type := 'range',
    p_premake := 3, p_default_table := false, p_jobmon := false,
    p_start_partition := to_char(date_trunc('month', now() - interval '90 days'), 'YYYY-MM-DD HH24:MI:SS'));
UPDATE partman.part_config
   SET retention = '90 days', retention_keep_table = false, infinite_time_partitions = true
 WHERE parent_table = 'public.occupancy_count';

SELECT partman.create_parent(
    p_parent_table := 'public.occupancy_hour', p_control := 'hour', p_interval := '1 year', p_type := 'range',
    p_premake := 1, p_default_table := false, p_jobmon := false,
    p_start_partition := to_char(date_trunc('year', now() - interval '2 years'), 'YYYY-MM-DD HH24:MI:SS'));
UPDATE partman.part_config
   SET retention = '2 years', retention_keep_table = false, infinite_time_partitions = true
 WHERE parent_table = 'public.occupancy_hour';
