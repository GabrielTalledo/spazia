-- Módulo scheduling · F5 (SPEC-028 §2.2, D-16, LOTE-F5-05): siembra de la tarea de plataforma anomaly_scan de reporting, diaria a las
-- 02:00 de Lima sobre el día anterior. La tabla scheduled_task es de scheduling, por eso la siembra vive aquí. Idempotente.

INSERT INTO scheduled_task (scheduled_task_id, scope, space_id, kind, cron_expr, run_at, title, timezone, params, enabled, next_run_at,
                            created_by)
SELECT gen_random_uuid(), 'global', NULL, 'anomaly_scan', '0 2 * * *', NULL, 'Revisión diaria de anomalías', 'America/Lima', '{}'::jsonb,
       TRUE, (date_trunc('day', now() AT TIME ZONE 'America/Lima') + interval '1 day 2 hours') AT TIME ZONE 'America/Lima', NULL
 WHERE NOT EXISTS (SELECT 1 FROM scheduled_task s WHERE s.scope = 'global' AND s.kind = 'anomaly_scan');
