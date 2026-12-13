-- CarePath v1 phase A1: person, department, app_user, staff_role and the
-- platform admin audit log.
--
-- Column shapes are the legacy final shapes (legacy V1, V7, V8, V9, V11, V20,
-- V39, V44) with these changes:
--   D9   person.national_id_hash is an HMAC-SHA256 (see NationalIdHasher); the
--        column also gets a lowercase-hex CHECK. capacity_override is not
--        created (D3: minors are blocked, so guardianship is not ported).
--   D10  platform_admin_audit_log.action allows ONBOARD.
--   D12  dropped: app_user.role, app_user.license_number,
--        staff_role.syndicate_number, staff_role.id_document_id,
--        staff_role.requested_staff_type, staff_role.approved_by_staff_role_id,
--        staff_role.approved_at; staff types LAB_TECHNICIAN, RADIOLOGIST,
--        BILLING_OFFICER.
--   A1   app_user.password_hash is nullable: an invited user has no password
--        until the invite is accepted (legacy stored a random placeholder hash).
--   R6   emails are stored lower-case, so per-facility UNIQUE and the
--        platform-admin ON CONFLICT cannot be bypassed by letter case.
--   R13  platform_admin loses the UPDATE grant A0 gave it (legacy: SELECT, INSERT).
--
-- Owned by Flyway; Hibernate runs in validate mode.

-- ---------------------------------------------------------------------------
-- person: one row per human, shared by every role they hold anywhere. Not
-- tenant-scoped. The national-ID hash is nullable: a staff member created by
-- invite or onboarding has supplied no national ID yet. At most one person per
-- known national ID. The plaintext is never stored; national_id_enc is the
-- AES-256-GCM ciphertext (NationalIdCipher), with person.id bound as associated
-- data.
-- ---------------------------------------------------------------------------
CREATE TABLE person (
    id                 BIGSERIAL    PRIMARY KEY,
    national_id_hash   VARCHAR(64),
    national_id_masked VARCHAR(20),
    national_id_enc    BYTEA,
    full_name          VARCHAR(200) NOT NULL,
    date_of_birth      DATE,
    gender             CHAR(1),
    birth_governorate  VARCHAR(50),
    phone              VARCHAR(30),
    email              VARCHAR(255),
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT ck_person_national_id_hash_hex
        CHECK (national_id_hash IS NULL OR national_id_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_person_email_lower
        CHECK (email IS NULL OR email = lower(email))
);

CREATE UNIQUE INDEX ux_person_national_id_hash
    ON person (national_id_hash) WHERE national_id_hash IS NOT NULL;

-- ---------------------------------------------------------------------------
-- department: legacy V1.
-- ---------------------------------------------------------------------------
CREATE TABLE department (
    id          BIGSERIAL    PRIMARY KEY,
    facility_id BIGINT       NOT NULL REFERENCES facility (id),
    name        VARCHAR(200) NOT NULL
);

CREATE INDEX ix_department_facility ON department (facility_id);

-- ---------------------------------------------------------------------------
-- app_user: a staff credential, always in exactly one facility. Email is
-- unique per facility, not globally. Authority is not on this row: it comes
-- from ACTIVE staff_role grants.
-- ---------------------------------------------------------------------------
CREATE TABLE app_user (
    id            BIGSERIAL    PRIMARY KEY,
    facility_id   BIGINT       NOT NULL REFERENCES facility (id),
    department_id BIGINT       REFERENCES department (id),
    person_id     BIGINT       REFERENCES person (id),
    full_name     VARCHAR(200) NOT NULL,
    email         VARCHAR(255) NOT NULL,
    password_hash VARCHAR(100),
    specialty     VARCHAR(100),
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT ux_app_user_facility_email UNIQUE (facility_id, email),
    CONSTRAINT ck_app_user_email_lower CHECK (email = lower(email)),
    -- An invited user has no password; an active one always has.
    CONSTRAINT ck_app_user_active_has_password CHECK (NOT active OR password_hash IS NOT NULL)
);

CREATE INDEX ix_app_user_person ON app_user (person_id);

-- ---------------------------------------------------------------------------
-- staff_role: one grant of one staff type to one person in one clinic.
-- Not tenant-filtered (clinic_id, not facility_id): grants are read across
-- clinics by person when a token is derived (A2). Every read names a clinic or
-- a person explicitly; StaffRoleRepositoryScopeTest enforces that.
--
-- Only ACTIVE authorizes. Status moves PENDING -> ACTIVE when the invite is
-- accepted (A2), and ACTIVE -> REJECTED on revoke. With no approve/reject queue
-- in the Beta (D11), REJECTED means "revoked", and rejected_reason says why.
-- ---------------------------------------------------------------------------
CREATE TABLE staff_role (
    id              BIGSERIAL   PRIMARY KEY,
    person_id       BIGINT      NOT NULL REFERENCES person (id),
    clinic_id       BIGINT      NOT NULL REFERENCES facility (id),
    app_user_id     BIGINT      REFERENCES app_user (id),
    staff_type      VARCHAR(20) NOT NULL
                        CHECK (staff_type IN ('ADMIN', 'DOCTOR', 'NURSE', 'RECEPTIONIST')),
    status          VARCHAR(20) NOT NULL DEFAULT 'PENDING'
                        CHECK (status IN ('PENDING', 'ACTIVE', 'REJECTED')),
    specialty       VARCHAR(100),
    job_title       VARCHAR(100),
    rejected_reason TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT ck_staff_role_doctor_specialty CHECK (
        staff_type <> 'DOCTOR' OR specialty IS NOT NULL),
    CONSTRAINT ck_staff_role_rejected_reason CHECK (
        status <> 'REJECTED' OR rejected_reason IS NOT NULL)
);

-- At most one active and one pending grant per (person, clinic, type). Partial,
-- so a revoked grant never blocks a new one.
CREATE UNIQUE INDEX ux_staff_role_active
    ON staff_role (person_id, clinic_id, staff_type) WHERE status = 'ACTIVE';
CREATE UNIQUE INDEX ux_staff_role_pending
    ON staff_role (person_id, clinic_id, staff_type) WHERE status = 'PENDING';
CREATE INDEX ix_staff_role_clinic_status ON staff_role (clinic_id, status);
CREATE INDEX ix_staff_role_person ON staff_role (person_id);
CREATE INDEX ix_staff_role_app_user ON staff_role (app_user_id) WHERE app_user_id IS NOT NULL;

-- ---------------------------------------------------------------------------
-- platform_admin: emails lower-case (R6).
-- ---------------------------------------------------------------------------
ALTER TABLE platform_admin
    ADD CONSTRAINT ck_platform_admin_email_lower CHECK (email = lower(email));

-- ---------------------------------------------------------------------------
-- platform_admin_audit_log: legacy V20 + V39, plus ONBOARD (D10). Append-only
-- for the application role (SELECT, INSERT). No foreign keys: an audit row must
-- always be writable and outlive what it names.
-- ---------------------------------------------------------------------------
CREATE TABLE platform_admin_audit_log (
    id                BIGSERIAL   PRIMARY KEY,
    platform_admin_id BIGINT,
    facility_id       BIGINT,
    action            VARCHAR(20) NOT NULL,
    reason            TEXT,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT platform_admin_audit_log_action_check
        CHECK (action IN ('ONBOARD', 'VERIFY', 'REJECT', 'SUSPEND', 'LOGIN_SUCCEEDED', 'LOGIN_FAILED')),
    CONSTRAINT platform_admin_audit_log_decision_names_both
        CHECK (action IN ('LOGIN_SUCCEEDED', 'LOGIN_FAILED')
               OR (platform_admin_id IS NOT NULL AND facility_id IS NOT NULL)),
    CONSTRAINT platform_admin_audit_log_success_names_admin
        CHECK (action <> 'LOGIN_SUCCEEDED' OR platform_admin_id IS NOT NULL)
);

CREATE INDEX ix_platform_admin_audit_log_facility
    ON platform_admin_audit_log (facility_id, created_at DESC);

-- ---------------------------------------------------------------------------
-- Least-privilege grants (conditional: the role may not exist everywhere).
-- No DELETE anywhere.
-- ---------------------------------------------------------------------------
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT SELECT, INSERT, UPDATE ON person, department, app_user, staff_role TO carepath_app;
        GRANT SELECT, INSERT ON platform_admin_audit_log TO carepath_app;
        GRANT USAGE, SELECT ON SEQUENCE person_id_seq, department_id_seq, app_user_id_seq,
            staff_role_id_seq, platform_admin_audit_log_id_seq TO carepath_app;
        REVOKE UPDATE ON platform_admin FROM carepath_app;
    END IF;
END
$$;
