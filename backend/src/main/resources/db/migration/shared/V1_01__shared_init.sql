-- Módulo shared · data-model §3.14 (rate_bucket, app_log), §1 (roles) y §5 (particiones y mantenimiento).
-- Fija los privilegios por defecto de spazia_app, la restricción de las particiones de registro y el mantenimiento horario de pg_partman.

-- Privilegios por defecto (ADR-0002, data-model §1): lo que cree spazia_owner a partir de aquí queda accesible a la aplicación sin DDL.
-- flyway_schema_history se creó antes y no recibe permisos.
ALTER DEFAULT PRIVILEGES FOR ROLE spazia_owner IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO spazia_app;

-- Auxiliar temporal de las migraciones (se elimina en V1_15): agenda un trabajo de pg_cron si la extensión existe en esta base.
-- En las bases clonadas por las pruebas no existe pg_cron y el trabajo se omite; en la base real queda agendado.
CREATE FUNCTION spazia_schedule(p_job text, p_schedule text, p_command text) RETURNS void
LANGUAGE plpgsql AS $$
BEGIN
    IF to_regnamespace('cron') IS NOT NULL THEN
        EXECUTE 'SELECT cron.schedule($1, $2, $3)' USING p_job, p_schedule, p_command;
    END IF;
END
$$;

-- Cubo de fichas por sujeto (RNF-13, AP-22). UNLOGGED [SUPUESTO]: perderlo en una caída solo reinicia los cupos.
CREATE UNLOGGED TABLE rate_bucket (
    scope text NOT NULL,
    subject_key text NOT NULL,
    tokens real NOT NULL,
    refilled_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_rate_bucket PRIMARY KEY (scope, subject_key),
    CONSTRAINT ck_rate_bucket_scope CHECK (scope IN ('api_client', 'ip', 'login', 'ai'))
);

-- Registro diagnóstico de la aplicación, particionado por día (D-18, RNF-20, DLT-020).
CREATE TABLE app_log (
    ts timestamptz NOT NULL,
    app_log_id uuid NOT NULL,
    level text NOT NULL,
    module text NOT NULL,
    message text NOT NULL,
    correlation_id uuid,
    msg_id uuid,
    traceparent text,
    context jsonb,
    CONSTRAINT pk_app_log PRIMARY KEY (ts, app_log_id),
    CONSTRAINT ck_app_log_level CHECK (level IN ('debug', 'info', 'warn', 'error'))
) PARTITION BY RANGE (ts);

CREATE INDEX ix_app_log_correlation ON app_log (correlation_id) WHERE correlation_id IS NOT NULL;
CREATE INDEX ix_app_log_msg ON app_log (msg_id) WHERE msg_id IS NOT NULL;
CREATE INDEX brin_app_log_ts ON app_log USING brin (ts);

-- Sin partición por defecto y con inicio en el intervalo que contiene now() - retención (SPEC-006 R38).
SELECT partman.create_parent(
    p_parent_table := 'public.app_log', p_control := 'ts', p_interval := '1 day', p_type := 'range',
    p_premake := 7, p_default_table := false, p_jobmon := false,
    p_start_partition := to_char(date_trunc('day', now() - interval '30 days'), 'YYYY-MM-DD HH24:MI:SS'));
UPDATE partman.part_config
   SET retention = '30 days', retention_keep_table = false, infinite_time_partitions = true
 WHERE parent_table = 'public.app_log';

-- La aplicación solo agrega registros (data-model §1).
REVOKE UPDATE, DELETE ON app_log FROM spazia_app;

-- Las particiones nuevas heredan los privilegios por defecto; este procedimiento les quita UPDATE y DELETE a las de app_log y audit_log.
CREATE PROCEDURE restrict_log_partitions()
LANGUAGE plpgsql AS $$
DECLARE
    part regclass;
BEGIN
    FOR part IN
        SELECT i.inhrelid::regclass
          FROM pg_inherits i
         WHERE i.inhparent IN (to_regclass('public.app_log'), to_regclass('public.audit_log'))
    LOOP
        EXECUTE format('REVOKE UPDATE, DELETE ON %s FROM spazia_app', part);
    END LOOP;
END
$$;
CALL restrict_log_partitions();

-- Trabajos de pg_cron como spazia_owner (nombres estables): mantenimiento de particiones y restricción de las nuevas.
SELECT spazia_schedule('spazia_partman_maintenance', '5 * * * *', 'CALL partman.run_maintenance_proc()');
SELECT spazia_schedule('spazia_restrict_log_partitions', '20 * * * *', 'CALL public.restrict_log_partitions()');
