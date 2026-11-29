-- Módulo scheduling · F5 (SPEC-025 §2.2, D-16, DPR-088, LOTE-F5-02): siembra de las tres tareas de plataforma de booking. La
-- tabla scheduled_task es de scheduling, por eso la siembra vive aquí y no en la migración de booking. Idempotente.

-- Sin autor, como el parte diario; no se duplican si ya existen.
INSERT INTO scheduled_task (scheduled_task_id, scope, space_id, kind, cron_expr, run_at, title, timezone, params, enabled, next_run_at,
                            created_by)
SELECT gen_random_uuid(), 'global', NULL, t.kind, t.cron, NULL, t.title, 'America/Lima', '{}'::jsonb, TRUE, t.next_run, NULL
  FROM (VALUES ('waitlist_offers', '* * * * *', 'Ofertas de la lista de espera', date_trunc('minute', now()) + interval '1 minute'),
               ('no_show_release', '*/5 * * * *', 'Liberación de reservas sin asistencia',
                date_trunc('hour', now()) + (floor(extract(minute FROM now()) / 5) + 1) * interval '5 minutes'),
               ('reservation_series', '0 3 * * *', 'Materialización de reservas recurrentes',
                (date_trunc('day', now() AT TIME ZONE 'America/Lima') + interval '1 day 3 hours') AT TIME ZONE 'America/Lima'))
       AS t (kind, cron, title, next_run)
 WHERE NOT EXISTS (SELECT 1 FROM scheduled_task s WHERE s.scope = 'global' AND s.kind = t.kind);
