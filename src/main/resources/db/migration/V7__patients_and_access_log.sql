-- CarePath v1: patients (A4) and the access log (A3).
--
-- patient: one row per person per clinic (ID-R9). A national-ID patient is
-- identified by the person it names; the number itself is never stored here or
-- anywhere else (D17), only person.national_id_hash. A passport patient keeps
-- the passport number, the only identifier such a patient has. birth_date,
-- gender and birth_governorate come from the national ID only (ID-R3), so a
-- passport patient has none. normalized_full_name is the Arabic-normalised key
-- the typed name is searched by (ID-R12, ID-R13). file_no is the clinic's own
-- running number, never reused; it replaces the legacy mrn that nothing wrote.
-- Insurance and photo columns are not created (roadmap Unknown #14, B5).
--
-- access_log: append-only (AUD-R5). No foreign keys, so a row outlives anything
-- it names, and a trigger refuses UPDATE and DELETE for every role, the owner
-- included. carepath_app gets SELECT and INSERT only.

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TABLE patient (
    id                         BIGSERIAL    PRIMARY KEY,
    facility_id                BIGINT       NOT NULL REFERENCES facility (id),
    person_id                  BIGINT       NOT NULL REFERENCES person (id),
    file_no                    BIGINT       NOT NULL,
    identifier_type            VARCHAR(20)  NOT NULL,
    passport_number            VARCHAR(20),
    full_name                  VARCHAR(200) NOT NULL,
    normalized_full_name       VARCHAR(200) NOT NULL,
    birth_date                 DATE,
    gender                     CHAR(1),
    birth_governorate          VARCHAR(50),
    phone                      VARCHAR(11)  NOT NULL,
    address                    TEXT,
    governorate                VARCHAR(50),
    occupation                 VARCHAR(100),
    marital_status             VARCHAR(20),
    emergency_contact_name     VARCHAR(200),
    emergency_contact_phone    VARCHAR(20),
    emergency_contact_relation VARCHAR(50),
    blood_type                 VARCHAR(3),
    created_at                 TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                 TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT ck_patient_identifier_type CHECK (identifier_type IN ('NATIONAL_ID', 'PASSPORT')),
    CONSTRAINT ck_patient_passport_number
        CHECK ((identifier_type = 'PASSPORT') = (passport_number IS NOT NULL)),
    CONSTRAINT ck_patient_gender CHECK (gender IS NULL OR gender IN ('M', 'F')),
    CONSTRAINT ck_patient_marital_status
        CHECK (marital_status IS NULL OR marital_status IN ('SINGLE', 'MARRIED', 'DIVORCED', 'WIDOWED')),
    CONSTRAINT ck_patient_blood_type
        CHECK (blood_type IS NULL OR blood_type IN ('A+', 'A-', 'B+', 'B-', 'AB+', 'AB-', 'O+', 'O-')),
    CONSTRAINT ck_patient_file_no CHECK (file_no > 0),
    CONSTRAINT ux_patient_facility_person UNIQUE (facility_id, person_id),
    CONSTRAINT ux_patient_facility_file_no UNIQUE (facility_id, file_no)
);

CREATE UNIQUE INDEX ux_patient_facility_passport
    ON patient (facility_id, passport_number) WHERE identifier_type = 'PASSPORT';
CREATE INDEX ix_patient_person ON patient (person_id);
CREATE INDEX ix_patient_facility_phone ON patient (facility_id, phone);
CREATE INDEX ix_patient_normalized_name_trgm ON patient USING gin (normalized_full_name gin_trgm_ops);

-- The clinic's next file number: one row per clinic, bumped with
-- INSERT … ON CONFLICT DO UPDATE … RETURNING, which serialises concurrent
-- registrations on the row lock.
CREATE TABLE patient_file_counter (
    facility_id  BIGINT PRIMARY KEY REFERENCES facility (id),
    last_file_no BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE access_log (
    id                BIGSERIAL    PRIMARY KEY,
    facility_id       BIGINT       NOT NULL,
    actor_type        VARCHAR(10)  NOT NULL DEFAULT 'STAFF',
    user_id           BIGINT,
    staff_role_id     BIGINT,
    actor_staff_types VARCHAR(120),
    patient_id        BIGINT,
    person_id         BIGINT,
    action            VARCHAR(100) NOT NULL,
    "timestamp"       TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT ck_access_log_actor_type CHECK (actor_type IN ('STAFF', 'PATIENT'))
);

CREATE INDEX ix_access_log_patient ON access_log (patient_id, "timestamp" DESC, id DESC);
CREATE INDEX ix_access_log_person ON access_log (person_id, "timestamp" DESC, id DESC)
    WHERE person_id IS NOT NULL;

CREATE FUNCTION carepath_reject_access_log_mutation() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'access_log is append-only: % is not allowed', TG_OP;
END
$$;

CREATE TRIGGER trg_access_log_no_update
    BEFORE UPDATE ON access_log
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_access_log_mutation();
CREATE TRIGGER trg_access_log_no_delete
    BEFORE DELETE ON access_log
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_access_log_mutation();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT SELECT, INSERT, UPDATE ON patient TO carepath_app;
        GRANT USAGE, SELECT ON SEQUENCE patient_id_seq TO carepath_app;
        GRANT SELECT, INSERT, UPDATE ON patient_file_counter TO carepath_app;
        GRANT SELECT, INSERT ON access_log TO carepath_app;
        GRANT USAGE, SELECT ON SEQUENCE access_log_id_seq TO carepath_app;
    END IF;
END
$$;
