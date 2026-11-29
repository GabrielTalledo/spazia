-- Módulo shared · F5 (DLT-028, LOTE-F5-07): alcance template_write de rate_bucket para el límite de 30 escrituras por minuto y
-- persona en las plantillas de espacio (FE-81). Aditiva: conserva todos los alcances de V202611292240.
ALTER TABLE rate_bucket DROP CONSTRAINT ck_rate_bucket_scope;
ALTER TABLE rate_bucket ADD CONSTRAINT ck_rate_bucket_scope
    CHECK (scope IN ('api_client', 'ip', 'login', 'ai', 'node_msg', 'node_burst', 'command_user', 'command_node',
                     'snapshot_hour', 'snapshot_day', 'webhook_admin', 'booking_user', 'fleet_write',
                     'command_task', 'work_write', 'template_write'));
