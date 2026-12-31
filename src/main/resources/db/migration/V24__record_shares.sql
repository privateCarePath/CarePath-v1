-- CarePath v1: a patient shares their record with one doctor by scanning a QR (D32, design 2026-12-30).
--
--   SHR-3  record_share_request: the code on the doctor's screen. Only the SHA-256 of the token is stored. Used
--          once, or refused, or replaced by the doctor's next one; at most one open for each doctor and file.
--   SHR-5  record_share: the patient agreed. It says who, to whom, to which text, and until when, and it keeps the
--          doctor role, the licence decision and the credential_version of the account and of the doctor's login it
--          was given under, because it ends with any of them (SHR-10).
--          record_share_clinic: each clinic agreed to, by the exact link to the account, so that linking a clinic
--          again doesn't bring it back.
--   SHR-9  record_share_end: the patient stopped it, or agreed to a newer one. A share that only ran out has no row.
--
-- What was agreed is append-only like visits: UPDATE and DELETE are refused by trigger, and carepath_app gets SELECT
-- and INSERT only. Nothing of another clinic's record is copied here. This migration only adds.

-- For the composite key that keeps a clinic and its link together.
ALTER TABLE patient_account_link ADD CONSTRAINT ux_patient_account_link_facility_id UNIQUE (facility_id, id);

CREATE TABLE record_share_request (
    id                BIGSERIAL   PRIMARY KEY,
    facility_id       BIGINT      NOT NULL REFERENCES facility (id),
    patient_id        BIGINT      NOT NULL,
    app_user_id       BIGINT      NOT NULL,
    staff_role_id     BIGINT      NOT NULL REFERENCES staff_role (id),
    doctor_licence_id BIGINT      NOT NULL REFERENCES doctor_licence (id),
    doctor_credential_version INTEGER NOT NULL,
    token_hash        VARCHAR(64) NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at        TIMESTAMPTZ NOT NULL,
    used_at           TIMESTAMPTZ,
    refused_at        TIMESTAMPTZ,
    replaced_at       TIMESTAMPTZ,

    CONSTRAINT fk_record_share_request_patient FOREIGN KEY (facility_id, patient_id)
        REFERENCES patient (facility_id, id),
    CONSTRAINT fk_record_share_request_doctor FOREIGN KEY (facility_id, app_user_id)
        REFERENCES app_user (facility_id, id),
    CONSTRAINT ux_record_share_request_hash UNIQUE (token_hash),
    CONSTRAINT ck_record_share_request_closed_once CHECK (num_nonnulls(used_at, refused_at, replaced_at) <= 1)
);

CREATE UNIQUE INDEX ux_record_share_request_open ON record_share_request (app_user_id, patient_id)
    WHERE used_at IS NULL AND refused_at IS NULL AND replaced_at IS NULL;
CREATE INDEX ix_record_share_request_doctor ON record_share_request (app_user_id, patient_id, id DESC);

CREATE TABLE record_share (
    id                 BIGSERIAL   PRIMARY KEY,
    request_id         BIGINT      NOT NULL REFERENCES record_share_request (id),
    patient_account_id BIGINT      NOT NULL REFERENCES patient_account (id),
    credential_version INTEGER     NOT NULL,
    facility_id        BIGINT      NOT NULL REFERENCES facility (id),
    patient_id         BIGINT      NOT NULL,
    app_user_id        BIGINT      NOT NULL,
    staff_role_id      BIGINT      NOT NULL REFERENCES staff_role (id),
    doctor_licence_id  BIGINT      NOT NULL REFERENCES doctor_licence (id),
    doctor_credential_version INTEGER NOT NULL,
    consent_version    VARCHAR(40) NOT NULL,
    consent_language   VARCHAR(2)  NOT NULL,
    agreed_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at         TIMESTAMPTZ NOT NULL,

    CONSTRAINT fk_record_share_patient FOREIGN KEY (facility_id, patient_id) REFERENCES patient (facility_id, id),
    CONSTRAINT fk_record_share_doctor FOREIGN KEY (facility_id, app_user_id) REFERENCES app_user (facility_id, id),
    -- Agreeing twice to one code gives one share, whatever the code does.
    CONSTRAINT ux_record_share_request UNIQUE (request_id),
    CONSTRAINT ck_record_share_language CHECK (consent_language IN ('AR', 'EN'))
);

CREATE INDEX ix_record_share_doctor ON record_share (app_user_id, patient_id, id DESC);
CREATE INDEX ix_record_share_account ON record_share (patient_account_id, id DESC);

CREATE TABLE record_share_clinic (
    share_id                BIGINT NOT NULL REFERENCES record_share (id),
    facility_id             BIGINT NOT NULL REFERENCES facility (id),
    patient_account_link_id BIGINT NOT NULL,

    PRIMARY KEY (share_id, facility_id),
    CONSTRAINT fk_record_share_clinic_link FOREIGN KEY (facility_id, patient_account_link_id)
        REFERENCES patient_account_link (facility_id, id)
);

CREATE TABLE record_share_end (
    share_id BIGINT      PRIMARY KEY REFERENCES record_share (id),
    reason   VARCHAR(10) NOT NULL,
    ended_at TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT ck_record_share_end_reason CHECK (reason IN ('STOPPED', 'REPLACED'))
);

CREATE FUNCTION carepath_reject_record_share_mutation() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION '% is append-only: % is not allowed', TG_TABLE_NAME, TG_OP;
END
$$;

CREATE TRIGGER trg_record_share_append_only
    BEFORE UPDATE OR DELETE ON record_share
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_record_share_mutation();
CREATE TRIGGER trg_record_share_clinic_append_only
    BEFORE UPDATE OR DELETE ON record_share_clinic
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_record_share_mutation();
CREATE TRIGGER trg_record_share_end_append_only
    BEFORE UPDATE OR DELETE ON record_share_end
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_record_share_mutation();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT SELECT, INSERT, UPDATE ON record_share_request TO carepath_app;
        GRANT SELECT, INSERT ON record_share, record_share_clinic, record_share_end TO carepath_app;
        GRANT USAGE, SELECT ON SEQUENCE record_share_request_id_seq, record_share_id_seq TO carepath_app;
    END IF;
END
$$;
