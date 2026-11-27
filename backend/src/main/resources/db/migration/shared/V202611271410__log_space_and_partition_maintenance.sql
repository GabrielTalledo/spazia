-- F3-06 (D-18): el mantenimiento de particiones deja de depender solo de pg_cron: el planificador (PARTITION_MAINTENANCE, SD-09) lo invoca con esta función.
-- Aditiva: solo agrega una función.

-- Mantenimiento de particiones con los privilegios del dueño: crea las futuras, aplica la retención (30 días en app_log, 1 año en
-- audit_log, 90 días en las lecturas) y quita UPDATE/DELETE a las nuevas de los registros. Idempotente, apta para reintentos.
CREATE FUNCTION maintain_log_partitions() RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, partman, pg_temp AS $$
BEGIN
    PERFORM partman.run_maintenance(p_jobmon := false);
    CALL restrict_log_partitions();
END
$$;
REVOKE ALL ON FUNCTION maintain_log_partitions() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION maintain_log_partitions() TO spazia_app;
