-- Módulo shared · F4 (SPEC-024 §2.1 E y SPEC-022 §2.1 E, LOTE-F4-01): único dueño del CHECK de alcances de rate_bucket en F4.
-- snapshot_hour y snapshot_day limitan la vista instantánea (INV-15); webhook_admin, las pruebas y reenvíos de webhook.
ALTER TABLE rate_bucket DROP CONSTRAINT ck_rate_bucket_scope;
ALTER TABLE rate_bucket ADD CONSTRAINT ck_rate_bucket_scope
    CHECK (scope IN ('api_client', 'ip', 'login', 'ai', 'node_msg', 'node_burst', 'command_user', 'command_node',
                     'snapshot_hour', 'snapshot_day', 'webhook_admin'));
