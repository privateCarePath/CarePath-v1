-- CarePath v1: re-sending a clinic's first-admin invite is a platform decision,
-- audited like ONBOARD and VERIFY. The decision constraint already requires an
-- admin and a facility on every non-login action, REINVITE included.

ALTER TABLE platform_admin_audit_log
    DROP CONSTRAINT platform_admin_audit_log_action_check,
    ADD CONSTRAINT platform_admin_audit_log_action_check
        CHECK (action IN ('ONBOARD', 'VERIFY', 'REJECT', 'SUSPEND', 'REINVITE', 'LOGIN_SUCCEEDED', 'LOGIN_FAILED'));
