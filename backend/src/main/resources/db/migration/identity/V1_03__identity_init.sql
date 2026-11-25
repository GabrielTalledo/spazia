-- Módulo identity · data-model §3.12: app_user, space_assignment, user_session, totp_factor y la purga de sesiones vencidas (§5).

CREATE TABLE app_user (
    app_user_id uuid NOT NULL,
    issuer text NOT NULL,
    subject text NOT NULL,
    email text NOT NULL,
    display_name text NOT NULL,
    avatar_color text NOT NULL,
    role text NOT NULL,
    status text NOT NULL,
    last_login_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_app_user PRIMARY KEY (app_user_id),
    CONSTRAINT uq_app_user_identity UNIQUE (issuer, subject),
    CONSTRAINT ck_app_user_role CHECK (role IN ('user', 'operator', 'admin')),
    CONSTRAINT ck_app_user_status CHECK (status IN ('active', 'disabled', 'anonymized'))
);

CREATE TABLE space_assignment (
    app_user_id uuid NOT NULL,
    space_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_space_assignment PRIMARY KEY (app_user_id, space_id),
    CONSTRAINT fk_space_assignment_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id),
    CONSTRAINT fk_space_assignment_space FOREIGN KEY (space_id) REFERENCES space (space_id)
);

CREATE TABLE user_session (
    token_hash bytea NOT NULL,
    app_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    last_seen_at timestamptz NOT NULL DEFAULT now(),
    idle_expires_at timestamptz NOT NULL,
    absolute_expires_at timestamptz NOT NULL,
    mfa_verified boolean NOT NULL,
    ip_trunc text NOT NULL,
    user_agent text NOT NULL,
    revoked_at timestamptz,
    CONSTRAINT pk_user_session PRIMARY KEY (token_hash),
    CONSTRAINT fk_user_session_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id)
);
CREATE INDEX ix_user_session_user ON user_session (app_user_id, created_at);

CREATE TABLE totp_factor (
    app_user_id uuid NOT NULL,
    secret_ciphertext bytea NOT NULL,
    confirmed_at timestamptz,
    last_used_step bigint NOT NULL,
    failed_attempts smallint NOT NULL DEFAULT 0,
    locked_until timestamptz,
    recovery_codes jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_totp_factor PRIMARY KEY (app_user_id),
    CONSTRAINT fk_totp_factor_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_totp_factor_attempts CHECK (failed_attempts >= 0)
);

-- Purga por lotes de sesiones vencidas (data-model §5, SPEC-006 R39).
CREATE PROCEDURE purge_user_session(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        DELETE FROM user_session
         WHERE ctid IN (SELECT ctid FROM user_session
                         WHERE idle_expires_at < now() OR absolute_expires_at < now()
                         LIMIT p_batch);
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;
SELECT spazia_schedule('spazia_purge_user_session', '10 * * * *', 'CALL public.purge_user_session()');
