-- Módulo shared · amplía los alcances del cubo de fichas (LOTE-F1-04, SPEC-006 R46, INV-15, DLT-028).
-- node_msg y node_burst miden la tasa por nodo en la ingesta; command_user y command_node los usa el ciclo de órdenes (LOTE-F1-06).
ALTER TABLE rate_bucket DROP CONSTRAINT ck_rate_bucket_scope;
ALTER TABLE rate_bucket ADD CONSTRAINT ck_rate_bucket_scope
    CHECK (scope IN ('api_client', 'ip', 'login', 'ai', 'node_msg', 'node_burst', 'command_user', 'command_node'));
