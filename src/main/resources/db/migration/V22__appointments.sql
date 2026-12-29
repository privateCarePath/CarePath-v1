-- CarePath v1: appointments (design 2026-12-29).
--
-- appointment holds one booking for a doctor and a clinic day, with its turn number and, if the clinic
-- wants one, a time. Until a patient without a file arrives, the row has the name and mobile they gave by
-- phone; then it names their file instead (APT-5). Its state changes, so carepath_app may UPDATE it, but no
-- row is ever deleted (APT-10).
--
-- appointment_counter hands out the numbers: one row per doctor and day, whose lock makes two bookings at
-- the same moment wait for each other.
--
-- The composite keys keep an appointment, its doctor and its patient in one clinic.

ALTER TABLE app_user ADD CONSTRAINT ux_app_user_facility_id UNIQUE (facility_id, id);

CREATE TABLE appointment (
    id          BIGSERIAL    PRIMARY KEY,
    facility_id BIGINT       NOT NULL REFERENCES facility (id),
    doctor_id   BIGINT       NOT NULL,
    day         DATE         NOT NULL,
    number      INTEGER      NOT NULL,
    at_time     TIME(0),
    patient_id  BIGINT,
    full_name   VARCHAR(200),
    phone       VARCHAR(11),
    note        VARCHAR(300),
    status      VARCHAR(20)  NOT NULL DEFAULT 'BOOKED',
    booked_by   BIGINT       NOT NULL REFERENCES app_user (id),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by  BIGINT       NOT NULL REFERENCES app_user (id),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    -- One more with every change, so whoever acts on an older reading is refused (APT-6).
    version     INTEGER      NOT NULL DEFAULT 1,

    CONSTRAINT fk_appointment_doctor FOREIGN KEY (facility_id, doctor_id) REFERENCES app_user (facility_id, id),
    CONSTRAINT fk_appointment_patient FOREIGN KEY (facility_id, patient_id) REFERENCES patient (facility_id, id),
    CONSTRAINT ck_appointment_status
        CHECK (status IN ('BOOKED', 'WAITING', 'WITH_DOCTOR', 'DONE', 'CANCELLED', 'NO_SHOW')),
    CONSTRAINT ck_appointment_number CHECK (number > 0),
    -- A patient's file, or a name and a mobile: never both, so there is one place where they are right.
    CONSTRAINT ck_appointment_who CHECK (CASE WHEN patient_id IS NULL
        THEN full_name IS NOT NULL AND phone IS NOT NULL
        ELSE full_name IS NULL AND phone IS NULL END),
    CONSTRAINT ck_appointment_arrived
        CHECK (status NOT IN ('WAITING', 'WITH_DOCTOR', 'DONE') OR patient_id IS NOT NULL),
    CONSTRAINT ux_appointment_number UNIQUE (doctor_id, day, number)
);

-- One open appointment of a patient for a doctor and day (APT-9).
CREATE UNIQUE INDEX ux_appointment_open_patient ON appointment (doctor_id, day, patient_id)
    WHERE patient_id IS NOT NULL AND status IN ('BOOKED', 'WAITING', 'WITH_DOCTOR');
-- Whose lists still have someone on them (APT-11).
CREATE INDEX ix_appointment_open_day ON appointment (facility_id, day)
    WHERE status IN ('BOOKED', 'WAITING', 'WITH_DOCTOR');

CREATE TABLE appointment_counter (
    facility_id BIGINT  NOT NULL REFERENCES facility (id),
    doctor_id   BIGINT  NOT NULL,
    day         DATE    NOT NULL,
    last_number INTEGER NOT NULL,

    PRIMARY KEY (doctor_id, day),
    CONSTRAINT fk_appointment_counter_doctor FOREIGN KEY (facility_id, doctor_id)
        REFERENCES app_user (facility_id, id)
);

CREATE FUNCTION carepath_reject_appointment_delete() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'An appointment is never deleted: cancel it';
END
$$;

CREATE TRIGGER trg_appointment_no_delete
    BEFORE DELETE ON appointment
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_appointment_delete();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT SELECT, INSERT, UPDATE ON appointment, appointment_counter TO carepath_app;
        GRANT USAGE, SELECT ON SEQUENCE appointment_id_seq TO carepath_app;
    END IF;
END
$$;
