-- CarePath v1 phase A2: refresh tokens, invite tokens and login attempts.
--
-- Legacy V2 (invite_token) and V6 (refresh_token, login_attempt), changed:
--   D16  refresh_token is STAFF-only; patient_account_id and the PATIENT branch
--        of the subject CHECK arrive with the portal in A7.
--   D14  invite_token.superseded_at: issuing a new invite closes the old one, and
--        a user has at most one open invite (ux_invite_token_open).
--   AUTH-R1/R4  login_attempt.identity_key is an HMAC (lowercase hex-64), never a
--        plaintext "STAFF:<facility>:<email>".
--   A1   no DELETE grant anywhere: a successful login resets the counters with an
--        UPDATE, and expired rows are purged by a privileged job (A11).
--
-- A replayed refresh token revokes every token of that user (legacy "family").

CREATE TABLE refresh_token (
    id             BIGSERIAL   PRIMARY KEY,
    subject_type   VARCHAR(10) NOT NULL CHECK (subject_type IN ('STAFF')),
    user_id        BIGINT      NOT NULL REFERENCES app_user (id),
    facility_id    BIGINT      NOT NULL REFERENCES facility (id),
    token_hash     VARCHAR(64) NOT NULL,
    issued_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at     TIMESTAMPTZ NOT NULL,
    used_at        TIMESTAMPTZ,
    revoked_at     TIMESTAMPTZ,
    revoked_reason VARCHAR(100),

    CONSTRAINT ux_refresh_token_hash UNIQUE (token_hash)
);

CREATE INDEX ix_refresh_token_user ON refresh_token (user_id);
CREATE INDEX ix_refresh_token_expires ON refresh_token (expires_at);

-- invite_token: legacy V2. Only the SHA-256 of the token is stored. Found by hash
-- on a public request with no tenant; its facility_id then binds the tenant.
CREATE TABLE invite_token (
    id            BIGSERIAL   PRIMARY KEY,
    facility_id   BIGINT      NOT NULL REFERENCES facility (id),
    user_id       BIGINT      NOT NULL REFERENCES app_user (id),
    token_hash    VARCHAR(64) NOT NULL,
    expires_at    TIMESTAMPTZ NOT NULL,
    used_at       TIMESTAMPTZ,
    superseded_at TIMESTAMPTZ,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT ux_invite_token_hash UNIQUE (token_hash)
);

CREATE INDEX ix_invite_token_user ON invite_token (user_id);
CREATE UNIQUE INDEX ux_invite_token_open
    ON invite_token (user_id) WHERE used_at IS NULL AND superseded_at IS NULL;

CREATE TABLE login_attempt (
    id                   BIGSERIAL   PRIMARY KEY,
    identity_key         VARCHAR(64) NOT NULL,
    consecutive_failures INT         NOT NULL DEFAULT 0,
    first_failure_at     TIMESTAMPTZ,
    last_failure_at      TIMESTAMPTZ,
    locked_until         TIMESTAMPTZ,

    CONSTRAINT ux_login_attempt_identity UNIQUE (identity_key),
    CONSTRAINT ck_login_attempt_identity_key_hex CHECK (identity_key ~ '^[0-9a-f]{64}$')
);

CREATE INDEX ix_login_attempt_last_failure ON login_attempt (last_failure_at);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT SELECT, INSERT, UPDATE ON refresh_token, invite_token, login_attempt TO carepath_app;
        GRANT USAGE, SELECT ON SEQUENCE refresh_token_id_seq, invite_token_id_seq, login_attempt_id_seq
            TO carepath_app;
    END IF;
END
$$;
