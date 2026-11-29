-- Módulo shared · F5 (DLT-028, LOTE-F5-04): alcance fleet_write de rate_bucket para el límite de 30 escrituras por minuto y persona
-- en las rutas de modos y de despliegue escalonado. Aditiva: conserva los alcances de V202611281150 y el booking_user de LOTE-F5-02
-- (V202611292023), para que el orden de las dos migraciones no borre ninguno. Agrega también command_task, que ya usa
-- CommandTaskHandler y no figuraba en ningún CHECK.
ALTER TABLE rate_bucket DROP CONSTRAINT ck_rate_bucket_scope;
ALTER TABLE rate_bucket ADD CONSTRAINT ck_rate_bucket_scope
    CHECK (scope IN ('api_client', 'ip', 'login', 'ai', 'node_msg', 'node_burst', 'command_user', 'command_node',
                     'snapshot_hour', 'snapshot_day', 'webhook_admin', 'booking_user', 'fleet_write',
                     'command_task'));
