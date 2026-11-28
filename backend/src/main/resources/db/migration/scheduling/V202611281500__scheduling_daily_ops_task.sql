-- Módulo scheduling · F4 (SPEC-021 R15, FE-113, SD-09, DLT-017): tarea global del parte operativo diario a las 06:00 de America/Lima
-- [SUPUESTO de hora]. Las tareas de plataforma que siembra el sistema no tienen autor: created_by admite nulo solo para ellas; las que
-- se crean por la API siguen guardando a quien las crea (TaskController). Aditiva e idempotente: no duplica la tarea si ya existe.
ALTER TABLE scheduled_task ALTER COLUMN created_by DROP NOT NULL;

INSERT INTO scheduled_task (scheduled_task_id, scope, space_id, kind, cron_expr, run_at, title, timezone, params, enabled, next_run_at,
                            created_by)
SELECT gen_random_uuid(), 'global', NULL, 'daily_ops_report', '0 6 * * *', NULL, 'Parte operativo diario', 'America/Lima',
       '{}'::jsonb, TRUE,
       (date_trunc('day', now() AT TIME ZONE 'America/Lima') + interval '6 hours'
           + CASE WHEN (now() AT TIME ZONE 'America/Lima')::time >= time '06:00' THEN interval '1 day' ELSE interval '0' END)
           AT TIME ZONE 'America/Lima',
       NULL
WHERE NOT EXISTS (SELECT 1 FROM scheduled_task WHERE scope = 'global' AND kind = 'daily_ops_report');
