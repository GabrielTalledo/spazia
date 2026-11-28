-- Módulo shared · SPEC-024 R16, ADR-0017: el respaldo lógico (pg_dump) corre como spazia_app, de solo lectura sobre lo que no escribe.
-- Aquí va lo que el dueño puede conceder; los permisos sobre el esquema partman y su configuración los pone db/bootstrap/bootstrap.sql.

-- Historial de Flyway: se creó antes de los privilegios por defecto (V1_01). No existe al aplicar las migraciones solo con psql (scripts/db-migrate).
DO $$
DECLARE
    rel regclass;
BEGIN
    IF to_regclass('public.flyway_schema_history') IS NOT NULL THEN
        GRANT SELECT ON public.flyway_schema_history TO spazia_app;
    END IF;
    -- Tablas plantilla de pg_partman: son del dueño y viven en el esquema partman.
    FOR rel IN
        SELECT c.oid::regclass FROM pg_class c
         WHERE c.relnamespace = to_regnamespace('partman') AND c.relkind = 'r' AND pg_get_userbyid(c.relowner) = current_user
    LOOP
        EXECUTE format('GRANT SELECT ON %s TO spazia_app', rel);
    END LOOP;
END
$$;

-- Lo que se cree después tampoco debe romper el volcado: plantillas nuevas y secuencias (hoy no hay ninguna en public).
ALTER DEFAULT PRIVILEGES FOR ROLE spazia_owner IN SCHEMA partman GRANT SELECT ON TABLES TO spazia_app;
ALTER DEFAULT PRIVILEGES FOR ROLE spazia_owner IN SCHEMA public GRANT SELECT ON SEQUENCES TO spazia_app;
