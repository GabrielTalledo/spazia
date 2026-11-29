-- Módulo scheduling · F5 (SPEC-025, SPEC-026, SPEC-028 y SPEC-029; ScheduledTask.kind de spazia-api 1.16.0): tipos nuevos.
-- Solo amplía el catálogo; cada tipo lo atiende el manejador de su módulo dueño (booking, notification, reporting, operations).
-- newsletter es por espacio; los demás son de plataforma y solo admiten alcance global (DLT-017).
ALTER TABLE scheduled_task
    DROP CONSTRAINT ck_scheduled_task_kind,
    ADD CONSTRAINT ck_scheduled_task_kind CHECK (kind IN (
        'report', 'bulletin', 'notice', 'command', 'maintenance_plan', 'purge', 'dump', 'recalc', 'cert_expiry',
        'partition_maintenance', 'daily_ops_report', 'waitlist_offers', 'no_show_release', 'reservation_series', 'newsletter',
        'telegram_poll', 'anomaly_scan', 'work_item_escalation')),
    DROP CONSTRAINT ck_scheduled_task_global_kind,
    ADD CONSTRAINT ck_scheduled_task_global_kind CHECK (
        scope = 'global' OR kind NOT IN ('purge', 'dump', 'partition_maintenance', 'cert_expiry', 'daily_ops_report',
                                         'waitlist_offers', 'no_show_release', 'reservation_series', 'telegram_poll',
                                         'anomaly_scan', 'work_item_escalation'));
