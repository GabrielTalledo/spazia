-- Módulo shared · F5 (DLT-028, DPR-088, LOTE-F5-02): alcance booking_user de rate_bucket para el límite de 10 por minuto y persona en
-- inscripciones a eventos, series y aceptaciones de ofertas. Aditiva: conserva todos los alcances de V202611281150.
ALTER TABLE rate_bucket DROP CONSTRAINT ck_rate_bucket_scope;
ALTER TABLE rate_bucket ADD CONSTRAINT ck_rate_bucket_scope
    CHECK (scope IN ('api_client', 'ip', 'login', 'ai', 'node_msg', 'node_burst', 'command_user', 'command_node',
                     'snapshot_hour', 'snapshot_day', 'webhook_admin', 'booking_user'));
