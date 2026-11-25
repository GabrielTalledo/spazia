-- Módulo audit · data-model §3.15: audit_log, de solo inserción (FE-61, DLT-019), particionada por mes con retención de 1 año.
-- Capas: privilegios (spazia_app solo SELECT e INSERT), guardián de filas y de TRUNCATE en la tabla padre, y control de la CI sobre las migraciones.

CREATE TABLE audit_log (
    ts timestamptz NOT NULL,
    audit_log_id uuid NOT NULL,
    actor_kind text NOT NULL,
    actor_id uuid,
    action text NOT NULL,
    entity_type text NOT NULL,
    entity_id uuid,
    space_id uuid,
    ip_trunc text,
    correlation_id uuid,
    detail jsonb NOT NULL,
    CONSTRAINT pk_audit_log PRIMARY KEY (ts, audit_log_id),
    CONSTRAINT ck_audit_log_actor CHECK (actor_kind IN ('user', 'task', 'api_client', 'system')),
    CONSTRAINT ck_audit_log_actor_id CHECK (actor_id IS NOT NULL OR actor_kind = 'system')
) PARTITION BY RANGE (ts);
CREATE INDEX ix_audit_log_actor ON audit_log (actor_id, ts DESC);
CREATE INDEX brin_audit_log_ts ON audit_log USING brin (ts);

-- Guardián: rechaza UPDATE, DELETE y TRUNCATE sobre la tabla padre, también del dueño (42501). El RAISE revierte la transacción;
-- el intento lo registra la aplicación en app_log y el motor en su registro (data-model §3.15).
CREATE FUNCTION audit_log_reject_mutation() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'audit_log es de solo inserción: % no está permitido', TG_OP USING ERRCODE = '42501';
END
$$;
CREATE TRIGGER trg_audit_log_reject_row BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_reject_mutation();
CREATE TRIGGER trg_audit_log_reject_truncate BEFORE TRUNCATE ON audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION audit_log_reject_mutation();

SELECT partman.create_parent(
    p_parent_table := 'public.audit_log', p_control := 'ts', p_interval := '1 month', p_type := 'range',
    p_premake := 3, p_default_table := false, p_jobmon := false,
    p_start_partition := to_char(date_trunc('month', now() - interval '1 year'), 'YYYY-MM-DD HH24:MI:SS'));
UPDATE partman.part_config
   SET retention = '1 year', retention_keep_table = false, infinite_time_partitions = true
 WHERE parent_table = 'public.audit_log';

-- La aplicación solo lee y agrega; sin UPDATE, DELETE, TRUNCATE, REFERENCES ni TRIGGER (data-model §1).
REVOKE UPDATE, DELETE ON audit_log FROM spazia_app;
CALL restrict_log_partitions();

-- Fin de las migraciones iniciales: el auxiliar de agenda de pg_cron ya no se usa.
DROP FUNCTION spazia_schedule(text, text, text);
