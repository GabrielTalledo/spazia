-- Módulo identity · F5 (SPEC-026 §2.1 y SPEC-030 §2.4, LOTE-F5-01): interruptores telegram (encendido) y
-- sensorthings_facade (apagado por omisión, ADR-0026: la fachada responde 404 mientras esté apagada).
ALTER TABLE feature_switch
    DROP CONSTRAINT ck_feature_switch_key,
    ADD CONSTRAINT ck_feature_switch_key CHECK (switch_key IN (
        'ai', 'ai_assistant', 'ai_report_summary', 'ai_daily_ops', 'email', 'public_api', 'webhooks', 'instant_view',
        'telegram', 'sensorthings_facade'));
INSERT INTO feature_switch (switch_key, enabled) VALUES ('telegram', true), ('sensorthings_facade', false)
ON CONFLICT (switch_key) DO NOTHING;
