-- CarePath v1: staff reset a forgotten password by email (SER-1 to 10).
--
-- Only a confirmed email gets a reset link. Emails were typed by an administrator and never
-- checked, so nobody here counts as confirmed: each person confirms once, with a code.
--
-- email_code holds the last code of a login, as a password hash. A new code replaces it.
-- password_reset_link holds the links people asked for themselves. They are apart from
-- invite_token on purpose: asking for one never closes an administrator's link, and
-- credential_version ends every link made before the login's last password.

ALTER TABLE app_user
    ADD COLUMN email_confirmed_at TIMESTAMPTZ;

CREATE TABLE email_code (
    user_id    BIGINT      PRIMARY KEY REFERENCES app_user (id),
    code_hash  VARCHAR(72) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    tries      INTEGER     NOT NULL DEFAULT 0
);

CREATE TABLE password_reset_link (
    id                 BIGSERIAL   PRIMARY KEY,
    facility_id        BIGINT      NOT NULL REFERENCES facility (id),
    user_id            BIGINT      NOT NULL REFERENCES app_user (id),
    token_hash         VARCHAR(64) NOT NULL UNIQUE,
    credential_version INTEGER     NOT NULL,
    expires_at         TIMESTAMPTZ NOT NULL,
    used_at            TIMESTAMPTZ,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT SELECT, INSERT, UPDATE ON email_code, password_reset_link TO carepath_app;
        GRANT USAGE, SELECT ON SEQUENCE password_reset_link_id_seq TO carepath_app;
    END IF;
END
$$;
