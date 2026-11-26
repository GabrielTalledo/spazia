-- Módulo identity · F2 (SPEC-002 adenda 1.5.0, data-model §3.12 y §9): listas de acceso, cuentas pendientes y de prueba,
-- y preferencias de apariencia. Migración aditiva: no cambia el significado de ninguna fila existente.

-- Lista de dominios permitidos (03 D-09, FE-83). El dominio se guarda en minúsculas; hd se compara contra esta tabla,
-- nunca contra un parámetro de la petición.
CREATE TABLE allowed_domain (
    domain text NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_allowed_domain PRIMARY KEY (domain),
    CONSTRAINT fk_allowed_domain_creator FOREIGN KEY (created_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_allowed_domain_format CHECK (domain = lower(domain) AND domain ~ '^[a-z0-9.-]{3,253}$')
);

-- Lista de correos permitidos (SD-11, DLT-027): cuentas fuera de los dominios, como la del tesista.
CREATE TABLE allowed_email (
    allowed_email_id uuid NOT NULL,
    email text NOT NULL,
    note text,
    created_by uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_allowed_email PRIMARY KEY (allowed_email_id),
    CONSTRAINT uq_allowed_email_email UNIQUE (email),
    CONSTRAINT fk_allowed_email_creator FOREIGN KEY (created_by) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_allowed_email_format CHECK (email = lower(email) AND char_length(email) <= 254 AND email ~ '^[^@\s]+@[^@\s]+$'),
    CONSTRAINT ck_allowed_email_note CHECK (note IS NULL OR char_length(note) <= 120)
);

-- Cuenta pendiente de aprobación (DLT-027, modo configurable; por defecto se rechaza sin crear fila).
ALTER TABLE app_user DROP CONSTRAINT ck_app_user_status;
ALTER TABLE app_user ADD CONSTRAINT ck_app_user_status CHECK (status IN ('active', 'disabled', 'anonymized', 'pending'));

-- Cuentas y sesiones de prueba (SD-11, ADR-0011). Una cuenta de prueba tiene un emisor propio que ningún ingreso OIDC
-- puede presentar, así que solo la orden operativa le abre sesión; la sesión de prueba vence en ≤ 2 h.
ALTER TABLE app_user ADD COLUMN is_test_account boolean NOT NULL DEFAULT false;
ALTER TABLE app_user ADD CONSTRAINT ck_app_user_test_account
    CHECK (is_test_account = (issuer = 'urn:spazia:test-account'));

ALTER TABLE user_session ADD COLUMN is_test boolean NOT NULL DEFAULT false;
ALTER TABLE user_session ADD CONSTRAINT ck_user_session_test_ttl
    CHECK (NOT is_test OR absolute_expires_at <= created_at + interval '2 hours');

-- Preferencias de apariencia (FE-95, DLT-021): un documento por persona, validado por el servidor contra el contrato.
CREATE TABLE user_preference (
    app_user_id uuid NOT NULL,
    prefs jsonb NOT NULL,
    version integer NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_user_preference PRIMARY KEY (app_user_id),
    CONSTRAINT fk_user_preference_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id) ON DELETE CASCADE,
    CONSTRAINT ck_user_preference_prefs CHECK (jsonb_typeof(prefs) = 'object'),
    CONSTRAINT ck_user_preference_version CHECK (version >= 1)
);
