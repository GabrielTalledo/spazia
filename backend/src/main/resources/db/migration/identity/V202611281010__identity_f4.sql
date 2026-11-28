-- Módulo identity · F4 (SPEC-019 §2.3 y SPEC-021 §2.3, LOTE-F4-01): interruptores de plataforma y espacios favoritos.
-- Migración aditiva sobre V1_03. feature_switch es global (sin space_id); favorite_space es dato de la persona.

CREATE TABLE feature_switch (
    switch_key text NOT NULL,
    enabled boolean NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid,
    CONSTRAINT pk_feature_switch PRIMARY KEY (switch_key),
    CONSTRAINT fk_feature_switch_user FOREIGN KEY (updated_by) REFERENCES app_user (app_user_id) ON DELETE SET NULL,
    CONSTRAINT ck_feature_switch_key CHECK (switch_key IN (
        'ai', 'ai_assistant', 'ai_report_summary', 'ai_daily_ops', 'email', 'public_api', 'webhooks', 'instant_view'))
);
INSERT INTO feature_switch (switch_key, enabled) VALUES
    ('ai', true), ('ai_assistant', true), ('ai_report_summary', true), ('ai_daily_ops', true),
    ('email', true), ('public_api', true), ('webhooks', true), ('instant_view', true);

-- El tope de 6 favoritos lo valida el servicio (setMyFavoriteSpaces reemplaza el conjunto en una transacción).
CREATE TABLE favorite_space (
    app_user_id uuid NOT NULL,
    space_id uuid NOT NULL,
    position smallint NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_favorite_space PRIMARY KEY (app_user_id, space_id),
    CONSTRAINT uq_favorite_space_position UNIQUE (app_user_id, position),
    CONSTRAINT fk_favorite_space_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id) ON DELETE CASCADE,
    CONSTRAINT fk_favorite_space_space FOREIGN KEY (space_id) REFERENCES space (space_id) ON DELETE CASCADE,
    CONSTRAINT ck_favorite_space_position CHECK (position BETWEEN 1 AND 6)
);
-- Audiencia por espacio (FE-29): usuarios que lo tienen como favorito.
CREATE INDEX ix_favorite_space_space ON favorite_space (space_id);
