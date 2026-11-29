-- Módulo assistant · CAMBIO-008 (FE-74, SPEC-019 R3, R12, R13): trazas del proveedor, huella de los bloqueos y caché del chat.
-- Aditiva: columnas nuevas y un CHECK que solo se amplía. Ninguna columna guarda texto de preguntas ni respuestas (D-10, LLM02).

ALTER TABLE ai_call
    ADD COLUMN provider_request_id text,
    ADD COLUMN effective_params jsonb;

ALTER TABLE ai_block_event
    ADD COLUMN content_sha256 text,
    ADD COLUMN content_length integer,
    ADD CONSTRAINT ck_ai_block_event_hash CHECK (content_sha256 IS NULL OR content_sha256 ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT ck_ai_block_event_length CHECK (content_length IS NULL OR content_length >= 0);

-- La caché de respuestas del chat (TTL corto, purga ya programada por expires_at) comparte la tabla de la caché de narraciones.
ALTER TABLE ai_response_cache DROP CONSTRAINT ck_ai_response_cache_feature;
ALTER TABLE ai_response_cache
    ADD CONSTRAINT ck_ai_response_cache_feature CHECK (feature IN ('assistant', 'report_summary', 'daily_ops'));
