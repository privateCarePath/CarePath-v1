-- CarePath v1 phase A7 (1 of 2): patient portal accounts. A clinic desk gives access
-- after checking the national-ID card (D19); nobody registers themselves.
--
--   POR-1  one account per person. No national ID here: the person holds the fingerprint.
--          credential_version goes up with every finished setup; an access token carries
--          the one it was issued under and is refused once they differ.
--   POR-3  patient_account_link joins an account to one clinic's patient file. One active
--          link per file; unlinking is soft and always says why. unlinked_by_staff_role_id
--          is null when a setup finished from another clinic's link did the unlinking.
--   POR-4  patient_setup_token holds only the SHA-256 of a one-time setup link, at most
--          one open per account.
--   POR-7  patient_refresh_token: the patient realm's own rotating sessions, shaped like
--          platform_refresh_token (V9), so no two realms share a credential.
--
-- None of these is tenant-scoped: an account belongs to a person, not to a clinic.
-- No DELETE grant, as everywhere else.

CREATE TABLE patient_account (
    id            BIGSERIAL    PRIMARY KEY,
    person_id     BIGINT       NOT NULL REFERENCES person (id),
    email         VARCHAR(255),
    password_hash VARCHAR(100),
    credential_version INTEGER   NOT NULL DEFAULT 0,
    status        VARCHAR(20)  NOT NULL DEFAULT 'PENDING_SETUP',
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    activated_at  TIMESTAMPTZ,

    CONSTRAINT ux_patient_account_person UNIQUE (person_id),
    CONSTRAINT ck_patient_account_status CHECK (status IN ('PENDING_SETUP', 'ACTIVE')),
    CONSTRAINT ck_patient_account_email_lower CHECK (email IS NULL OR email = lower(email)),
    CONSTRAINT ck_patient_account_active CHECK (
        status <> 'ACTIVE'
        OR (email IS NOT NULL AND password_hash IS NOT NULL AND activated_at IS NOT NULL))
);

CREATE UNIQUE INDEX ux_patient_account_email ON patient_account (email) WHERE email IS NOT NULL;

CREATE TABLE patient_account_link (
    id                        BIGSERIAL    PRIMARY KEY,
    patient_account_id        BIGINT       NOT NULL REFERENCES patient_account (id),
    patient_id                BIGINT       NOT NULL REFERENCES patient (id),
    facility_id               BIGINT       NOT NULL REFERENCES facility (id),
    linked_by_staff_role_id   BIGINT       NOT NULL REFERENCES staff_role (id),
    linked_at                 TIMESTAMPTZ  NOT NULL DEFAULT now(),
    unlinked_at               TIMESTAMPTZ,
    unlinked_by_staff_role_id BIGINT       REFERENCES staff_role (id),
    unlink_reason             VARCHAR(500),

    CONSTRAINT ck_patient_account_link_unlinked CHECK (
        (unlinked_at IS NULL) = (unlink_reason IS NULL)
        AND (unlinked_at IS NOT NULL OR unlinked_by_staff_role_id IS NULL))
);

CREATE UNIQUE INDEX ux_patient_account_link_active
    ON patient_account_link (patient_id) WHERE unlinked_at IS NULL;
CREATE INDEX ix_patient_account_link_account ON patient_account_link (patient_account_id);

CREATE TABLE patient_setup_token (
    id                       BIGSERIAL   PRIMARY KEY,
    patient_account_id       BIGINT      NOT NULL REFERENCES patient_account (id),
    patient_id               BIGINT      NOT NULL REFERENCES patient (id),
    facility_id              BIGINT      NOT NULL REFERENCES facility (id),
    created_by_staff_role_id BIGINT      NOT NULL REFERENCES staff_role (id),
    token_hash               VARCHAR(64) NOT NULL,
    expires_at               TIMESTAMPTZ NOT NULL,
    used_at                  TIMESTAMPTZ,
    superseded_at            TIMESTAMPTZ,
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT ux_patient_setup_token_hash UNIQUE (token_hash)
);

CREATE UNIQUE INDEX ux_patient_setup_token_open
    ON patient_setup_token (patient_account_id) WHERE used_at IS NULL AND superseded_at IS NULL;
CREATE INDEX ix_patient_setup_token_patient ON patient_setup_token (patient_id);

CREATE TABLE patient_refresh_token (
    id                 BIGSERIAL   PRIMARY KEY,
    patient_account_id BIGINT      NOT NULL REFERENCES patient_account (id),
    token_hash         VARCHAR(64) NOT NULL,
    session_started_at TIMESTAMPTZ NOT NULL,
    issued_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at         TIMESTAMPTZ NOT NULL,
    used_at            TIMESTAMPTZ,
    revoked_at         TIMESTAMPTZ,
    revoked_reason     VARCHAR(100),

    CONSTRAINT ux_patient_refresh_token_hash UNIQUE (token_hash)
);

CREATE INDEX ix_patient_refresh_token_account ON patient_refresh_token (patient_account_id);
CREATE INDEX ix_patient_refresh_token_expires ON patient_refresh_token (expires_at);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT SELECT, INSERT, UPDATE
            ON patient_account, patient_account_link, patient_setup_token, patient_refresh_token
            TO carepath_app;
        GRANT USAGE, SELECT
            ON SEQUENCE patient_account_id_seq, patient_account_link_id_seq, patient_setup_token_id_seq,
                patient_refresh_token_id_seq
            TO carepath_app;
    END IF;
END
$$;
