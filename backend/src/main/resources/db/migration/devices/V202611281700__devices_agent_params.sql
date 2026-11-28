-- Módulo devices · LOTE-F4-07 (ADR-0024 P2, SPEC-024 §7.2, FE-67): esquema de parámetros del conteo registrado con cada
-- versión del agente. El nodo solo reporta su referencia {version, sha256} en el Shadow (límite de 8 KB); el núcleo
-- resuelve aquí el esquema por versión y exige que el hash coincida antes de validar la configuración.

ALTER TABLE agent_release
    ADD COLUMN params_schema jsonb,
    ADD COLUMN params_schema_sha256 text,
    ADD CONSTRAINT ck_agent_release_params_schema_type CHECK (params_schema IS NULL OR jsonb_typeof(params_schema) = 'object'),
    ADD CONSTRAINT ck_agent_release_params_schema_size CHECK (params_schema IS NULL OR octet_length(params_schema::text) <= 8192),
    ADD CONSTRAINT ck_agent_release_params_schema_sha256 CHECK (params_schema_sha256 IS NULL OR params_schema_sha256 ~ '^[0-9a-f]{64}$'),
    -- El hash existe si y solo si hay esquema: sin él no hay nada que verificar.
    ADD CONSTRAINT ck_agent_release_params_schema_pair CHECK ((params_schema IS NULL) = (params_schema_sha256 IS NULL));
