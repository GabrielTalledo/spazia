-- Módulo telemetry · data-model §3.3: reading_minute (mensual), reading_hour (anual), reading_day y space_state.
-- Los agregados admiten nulo solo con n = 0 («sin dato», nunca 0: INV-03); las series referencian space_variable (D-11).

CREATE TABLE reading_minute (
    space_id uuid NOT NULL,
    variable_id smallint NOT NULL,
    ts timestamptz NOT NULL,
    mean real,
    min real,
    max real,
    n smallint NOT NULL,
    node_id uuid NOT NULL,
    msg_id uuid NOT NULL,
    ts_skewed boolean NOT NULL DEFAULT false,
    ingested_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_reading_minute PRIMARY KEY (space_id, variable_id, ts),
    CONSTRAINT fk_reading_minute_space_variable FOREIGN KEY (space_id, variable_id) REFERENCES space_variable (space_id, variable_id),
    CONSTRAINT ck_reading_minute_n CHECK (
        n >= 0 AND ((n = 0) = (mean IS NULL AND min IS NULL AND max IS NULL)) AND (n = 0 OR (mean IS NOT NULL AND min IS NOT NULL AND max IS NOT NULL)))
) PARTITION BY RANGE (ts);
CREATE INDEX brin_reading_minute_ingested ON reading_minute USING brin (ingested_at);

-- Particionada por año en hour (03 D-04 (a)); se recalcula desde el minuto (PD-16, INV-18).
CREATE TABLE reading_hour (
    space_id uuid NOT NULL,
    variable_id smallint NOT NULL,
    hour timestamptz NOT NULL,
    sum double precision NOT NULL,
    min real,
    max real,
    mean real,
    n integer NOT NULL,
    computed_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_reading_hour PRIMARY KEY (space_id, variable_id, hour),
    CONSTRAINT fk_reading_hour_space_variable FOREIGN KEY (space_id, variable_id) REFERENCES space_variable (space_id, variable_id),
    CONSTRAINT ck_reading_hour_n CHECK (
        n >= 0 AND ((n = 0) = (mean IS NULL AND min IS NULL AND max IS NULL)) AND (n = 0 OR (mean IS NOT NULL AND min IS NOT NULL AND max IS NOT NULL)))
) PARTITION BY RANGE (hour);

CREATE TABLE reading_day (
    space_id uuid NOT NULL,
    variable_id smallint NOT NULL,
    day date NOT NULL,
    sum double precision NOT NULL,
    min real,
    max real,
    mean real,
    n integer NOT NULL,
    computed_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_reading_day PRIMARY KEY (space_id, variable_id, day),
    CONSTRAINT fk_reading_day_space_variable FOREIGN KEY (space_id, variable_id) REFERENCES space_variable (space_id, variable_id),
    CONSTRAINT ck_reading_day_n CHECK (
        n >= 0 AND ((n = 0) = (mean IS NULL AND min IS NULL AND max IS NULL)) AND (n = 0 OR (mean IS NOT NULL AND min IS NOT NULL AND max IS NOT NULL)))
);

-- Último valor por variable, monótono en ts (CFL-024, R14).
CREATE TABLE space_state (
    space_id uuid NOT NULL,
    variable_id smallint NOT NULL,
    value real,
    category text,
    ts timestamptz NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_space_state PRIMARY KEY (space_id, variable_id),
    CONSTRAINT fk_space_state_space_variable FOREIGN KEY (space_id, variable_id) REFERENCES space_variable (space_id, variable_id),
    CONSTRAINT ck_space_state_category CHECK (value IS NOT NULL OR category IS NULL)
);

SELECT partman.create_parent(
    p_parent_table := 'public.reading_minute', p_control := 'ts', p_interval := '1 month', p_type := 'range',
    p_premake := 3, p_default_table := false, p_jobmon := false,
    p_start_partition := to_char(date_trunc('month', now() - interval '90 days'), 'YYYY-MM-DD HH24:MI:SS'));
UPDATE partman.part_config
   SET retention = '90 days', retention_keep_table = false, infinite_time_partitions = true
 WHERE parent_table = 'public.reading_minute';

SELECT partman.create_parent(
    p_parent_table := 'public.reading_hour', p_control := 'hour', p_interval := '1 year', p_type := 'range',
    p_premake := 1, p_default_table := false, p_jobmon := false,
    p_start_partition := to_char(date_trunc('year', now() - interval '2 years'), 'YYYY-MM-DD HH24:MI:SS'));
UPDATE partman.part_config
   SET retention = '2 years', retention_keep_table = false, infinite_time_partitions = true
 WHERE parent_table = 'public.reading_hour';
