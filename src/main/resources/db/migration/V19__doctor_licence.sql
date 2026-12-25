-- CarePath v1: the doctor licence check (LIC-1 to 15).
--
-- One row for each number a doctor sends for checking. A login has at most one that is open
-- (waiting or verified); sending another number while one waits closes it as REPLACED, and
-- so does an invite with another specialty, which sends the same number again. A
-- decided row keeps the date and reason of the latest decision, and platform_admin_audit_log
-- keeps every decision. Nobody is entered as verified here: every doctor sends their number.
--
-- The number is a syndicate's registration number, never a national ID: 14 digits don't fit.
-- It is compared by the same key as a clinic's licence number (V8).

CREATE TABLE doctor_licence (
    id           BIGSERIAL   PRIMARY KEY,
    clinic_id    BIGINT      NOT NULL REFERENCES facility (id),
    app_user_id  BIGINT      NOT NULL REFERENCES app_user (id),
    syndicate    VARCHAR(20) NOT NULL,
    number       VARCHAR(40) NOT NULL,
    number_key   VARCHAR(40) GENERATED ALWAYS AS (carepath_license_key(number)) STORED,
    state        VARCHAR(10) NOT NULL DEFAULT 'PENDING',
    submitted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    decided_at   TIMESTAMPTZ,
    reason       VARCHAR(500),

    CONSTRAINT ck_doctor_licence_syndicate CHECK (syndicate IN ('DOCTORS', 'DENTISTS', 'PHYSIOTHERAPISTS')),
    CONSTRAINT ck_doctor_licence_state
        CHECK (state IN ('PENDING', 'VERIFIED', 'REJECTED', 'WITHDRAWN', 'REPLACED')),
    CONSTRAINT ck_doctor_licence_number CHECK (number_key ~ '^[0-9A-Z]{3,12}$'),
    CONSTRAINT ck_doctor_licence_decided
        CHECK ((decided_at IS NOT NULL) = (state IN ('VERIFIED', 'REJECTED', 'WITHDRAWN'))
               AND (reason IS NOT NULL) = (state IN ('REJECTED', 'WITHDRAWN')))
);

CREATE UNIQUE INDEX ux_doctor_licence_open ON doctor_licence (app_user_id) WHERE state IN ('PENDING', 'VERIFIED');
-- A login's latest request, the operator's lists, and the same number elsewhere.
CREATE INDEX ix_doctor_licence_login ON doctor_licence (app_user_id, id DESC);
CREATE INDEX ix_doctor_licence_state ON doctor_licence (state, submitted_at, id);
CREATE INDEX ix_doctor_licence_number ON doctor_licence (syndicate, number_key);
CREATE INDEX ix_doctor_licence_clinic ON doctor_licence (clinic_id);

-- A decision on a licence also names the request it was made on.
ALTER TABLE platform_admin_audit_log
    ADD COLUMN doctor_licence_id BIGINT,
    DROP CONSTRAINT platform_admin_audit_log_action_check,
    ADD CONSTRAINT platform_admin_audit_log_action_check
        CHECK (action IN ('ONBOARD', 'VERIFY', 'REJECT', 'SUSPEND', 'REINVITE', 'LOGIN_SUCCEEDED', 'LOGIN_FAILED',
                          'LOGOUT', 'REFRESH_REUSE', 'DOCTOR_VERIFY', 'DOCTOR_REJECT', 'DOCTOR_WITHDRAW')),
    ADD CONSTRAINT platform_admin_audit_log_names_licence
        CHECK ((doctor_licence_id IS NOT NULL) = (action IN ('DOCTOR_VERIFY', 'DOCTOR_REJECT', 'DOCTOR_WITHDRAW')));

CREATE INDEX ix_platform_admin_audit_log_licence ON platform_admin_audit_log (doctor_licence_id)
    WHERE doctor_licence_id IS NOT NULL;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT SELECT, INSERT, UPDATE ON doctor_licence TO carepath_app;
        GRANT USAGE, SELECT ON SEQUENCE doctor_licence_id_seq TO carepath_app;
    END IF;
END
$$;
