-- Bootstrap de la base (SPEC-006 R37, ADR-0002, data-model §1): extensiones, roles y permisos previos a Flyway.
-- Lo ejecuta el usuario administrativo (superusuario local; rds_superuser en RDS) antes de la primera migración,
-- porque CREATE EXTENSION de pg_partman y pg_cron exige privilegios que spazia_owner no tiene.
-- Es idempotente: puede correr varias veces. Las contraseñas de los roles no están aquí: las pone cada entorno desde su secreto.

CREATE EXTENSION IF NOT EXISTS btree_gist;
CREATE SCHEMA IF NOT EXISTS partman;
CREATE EXTENSION IF NOT EXISTS pg_partman SCHEMA partman;
-- pg_cron solo puede crearse en la base de cron.database_name; en las demás (p. ej. las clonadas por las pruebas) se omite.
DO $$
BEGIN
  IF current_setting('cron.database_name', true) = current_database() THEN
    CREATE EXTENSION IF NOT EXISTS pg_cron;
  END IF;
END
$$;

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'spazia_owner') THEN
    CREATE ROLE spazia_owner LOGIN;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'spazia_app') THEN
    CREATE ROLE spazia_app LOGIN;
  END IF;
END
$$;

-- Sin DDL para la aplicación: nadie crea objetos en public salvo el dueño (PostgreSQL 15 en adelante ya lo revoca; se fija aquí).
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO spazia_owner;
GRANT USAGE ON SCHEMA public TO spazia_app;

-- pg_partman: el dueño crea y mantiene las particiones (create_parent y run_maintenance_proc).
GRANT USAGE, CREATE ON SCHEMA partman TO spazia_owner;
GRANT ALL ON ALL TABLES IN SCHEMA partman TO spazia_owner;
GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA partman TO spazia_owner;
GRANT EXECUTE ON ALL PROCEDURES IN SCHEMA partman TO spazia_owner;
-- Respaldo lógico (ADR-0017): la aplicación solo lee la configuración de particiones; el dueño no puede concederlo.
GRANT USAGE ON SCHEMA partman TO spazia_app;
GRANT SELECT ON partman.part_config, partman.part_config_sub TO spazia_app;

-- pg_cron: el dueño agenda el mantenimiento y las purgas.
DO $$
BEGIN
  IF to_regnamespace('cron') IS NOT NULL THEN
    GRANT USAGE ON SCHEMA cron TO spazia_owner;
  END IF;
END
$$;
