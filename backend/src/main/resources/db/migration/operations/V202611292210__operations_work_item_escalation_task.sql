-- FE-24 (SPEC-029 R13, DPR-081): fila global que programa el recordatorio y el escalamiento de tareas vencidas.
INSERT INTO scheduled_task (scheduled_task_id, scope, space_id, kind, cron_expr, run_at, title, timezone, params, enabled, next_run_at,
                            created_by)
SELECT gen_random_uuid(), 'global', NULL, 'work_item_escalation', '*/15 * * * *', NULL, 'Recordatorio de tareas vencidas',
       'America/Lima', '{}'::jsonb, TRUE, date_trunc('minute', now()) + interval '1 minute', NULL
 WHERE NOT EXISTS (SELECT 1 FROM scheduled_task WHERE scope = 'global' AND kind = 'work_item_escalation');
