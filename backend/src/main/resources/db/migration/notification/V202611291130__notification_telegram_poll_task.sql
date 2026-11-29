-- Módulo notification · F5 (SPEC-026 R14, FE-37, D-16): siembra la tarea global telegram_poll que atiende el manejador de este módulo,
-- cada minuto [SUPUESTO] para que un código de 10 minutos se vincule a tiempo. Sin autor, como las tareas de plataforma (V202611281500).
-- Con el interruptor apagado o sin token configurado la ejecución no llama a ningún servicio. Aditiva e idempotente.
INSERT INTO scheduled_task (scheduled_task_id, scope, space_id, kind, cron_expr, run_at, title, timezone, params, enabled, next_run_at,
                            created_by)
SELECT gen_random_uuid(), 'global', NULL, 'telegram_poll', '* * * * *', NULL, 'Vinculación con Telegram', 'America/Lima',
       '{}'::jsonb, TRUE, date_trunc('minute', now()) + interval '1 minute', NULL
WHERE NOT EXISTS (SELECT 1 FROM scheduled_task WHERE scope = 'global' AND kind = 'telegram_poll');
