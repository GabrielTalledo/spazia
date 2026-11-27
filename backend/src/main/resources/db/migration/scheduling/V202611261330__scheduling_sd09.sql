-- Módulo scheduling · F3 (FE-118, RF-18, D-16, SD-09, DLT-017; SPEC-002 adenda 1.6.0). Catálogo SD-09 completo, fecha fija además de
-- la expresión periódica, nombre visible y reintento programado. El motor (LOTE-F3-02) reclama con FOR UPDATE SKIP LOCKED.

-- SD-09: reporte diario y semanal (report con params.period), boletín, publicación de avisos (notice), orden programada al nodo y
-- mensaje de pantalla (command), mantenimiento de particiones, recálculo de agregados, depuración por retención (purge), volcado
-- lógico (dump), vencimiento de certificados y parte operativo diario. maintenance_plan se conserva (V1_10).
-- Las de plataforma solo existen con alcance global (las crea admin, DLT-017); el resto puede ser de un espacio.
ALTER TABLE scheduled_task
    ALTER COLUMN cron_expr DROP NOT NULL,
    ADD COLUMN run_at timestamptz,
    ADD COLUMN title text,
    DROP CONSTRAINT ck_scheduled_task_kind,
    ADD CONSTRAINT ck_scheduled_task_kind CHECK (kind IN (
        'report', 'bulletin', 'notice', 'command', 'maintenance_plan', 'purge', 'dump', 'recalc', 'cert_expiry',
        'partition_maintenance', 'daily_ops_report')),
    ADD CONSTRAINT ck_scheduled_task_when CHECK ((cron_expr IS NULL) <> (run_at IS NULL)),
    ADD CONSTRAINT ck_scheduled_task_global_kind CHECK (
        scope = 'global' OR kind NOT IN ('purge', 'dump', 'partition_maintenance', 'cert_expiry', 'daily_ops_report')),
    ADD CONSTRAINT ck_scheduled_task_title CHECK (title IS NULL OR char_length(title) BETWEEN 1 AND 80);
-- Consulta: tareas de un espacio (rutas espejo de operator, DLT-036).
CREATE INDEX ix_scheduled_task_space ON scheduled_task (space_id, created_at DESC) WHERE space_id IS NOT NULL;

-- Reintentos (D-16, SD-09): 3 con espera exponencial; la ejecución fallida con retry_at no nulo espera su reintento en la misma
-- ventana (uq_task_run_window), con attempt de 1 a 4.
ALTER TABLE task_run
    ADD COLUMN retry_at timestamptz,
    ADD CONSTRAINT ck_task_run_retry CHECK (retry_at IS NULL OR (status = 'failed' AND attempt <= 3));
CREATE INDEX ix_task_run_retry ON task_run (retry_at) WHERE retry_at IS NOT NULL;
CREATE INDEX ix_task_run_task ON task_run (scheduled_task_id, scheduled_for DESC);
