-- CarePath v1, disadvantage #6: the platform operator's session survives a reload.
--
-- The operator gets their own rotating refresh token, kept apart from the staff
-- refresh_token table (whose user_id and facility_id are staff columns) so the two
-- realms never share a credential. Each token expires at
-- min(issued_at + idle window, session_started_at + session cap); session_started_at
-- is carried unchanged through rotations so the cap counts from sign-in.

CREATE TABLE platform_refresh_token (
    id                 BIGSERIAL   PRIMARY KEY,
    platform_admin_id  BIGINT      NOT NULL REFERENCES platform_admin (id),
    token_hash         VARCHAR(64) NOT NULL,
    session_started_at TIMESTAMPTZ NOT NULL,
    issued_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at         TIMESTAMPTZ NOT NULL,
    used_at            TIMESTAMPTZ,
    revoked_at         TIMESTAMPTZ,
    revoked_reason     VARCHAR(100),

    CONSTRAINT ux_platform_refresh_token_hash UNIQUE (token_hash)
);

CREATE INDEX ix_platform_refresh_token_admin ON platform_refresh_token (platform_admin_id);
CREATE INDEX ix_platform_refresh_token_expires ON platform_refresh_token (expires_at);

-- Sign-out and a detected replay are audited; like the login actions they name no
-- facility (a replay may name no admin either, but ours always does).
ALTER TABLE platform_admin_audit_log
    DROP CONSTRAINT platform_admin_audit_log_action_check,
    ADD CONSTRAINT platform_admin_audit_log_action_check
        CHECK (action IN ('ONBOARD', 'VERIFY', 'REJECT', 'SUSPEND', 'REINVITE', 'LOGIN_SUCCEEDED', 'LOGIN_FAILED',
                          'LOGOUT', 'REFRESH_REUSE')),
    DROP CONSTRAINT platform_admin_audit_log_decision_names_both,
    ADD CONSTRAINT platform_admin_audit_log_decision_names_both
        CHECK (action IN ('LOGIN_SUCCEEDED', 'LOGIN_FAILED', 'LOGOUT', 'REFRESH_REUSE')
               OR (platform_admin_id IS NOT NULL AND facility_id IS NOT NULL));
