-- CarePath v1: every step of an appointment (design 2026-12-29, the day's queue, QUE-2).
--
-- appointment keeps where the patient stands now. appointment_event keeps how they got there: from, to, whose
-- list and number, the visit that closed the turn, who and when. from_status is null for the booking itself.
-- Moving writes the same state twice; a visit written after "Done" writes DONE to DONE and names the visit.
--
-- Append-only like visits: UPDATE and DELETE are refused by trigger, and carepath_app gets SELECT and INSERT
-- only. This migration only adds, so the version of the app before it still runs; it writes no events.

-- For the composite keys, which keep an event, its appointment, its doctor and its visit in one clinic.
ALTER TABLE appointment ADD CONSTRAINT ux_appointment_facility_id UNIQUE (facility_id, id);
ALTER TABLE visit ADD CONSTRAINT ux_visit_facility_id UNIQUE (facility_id, id);

CREATE TABLE appointment_event (
    id             BIGSERIAL   PRIMARY KEY,
    facility_id    BIGINT      NOT NULL REFERENCES facility (id),
    appointment_id BIGINT      NOT NULL,
    from_status    VARCHAR(20),
    to_status      VARCHAR(20) NOT NULL,
    doctor_id      BIGINT      NOT NULL,
    day            DATE        NOT NULL,
    number         INTEGER     NOT NULL,
    visit_id       BIGINT,
    by_user        BIGINT      NOT NULL REFERENCES app_user (id),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT fk_appointment_event_appointment FOREIGN KEY (facility_id, appointment_id)
        REFERENCES appointment (facility_id, id),
    CONSTRAINT fk_appointment_event_doctor FOREIGN KEY (facility_id, doctor_id) REFERENCES app_user (facility_id, id),
    CONSTRAINT fk_appointment_event_visit FOREIGN KEY (facility_id, visit_id) REFERENCES visit (facility_id, id),
    CONSTRAINT ck_appointment_event_from
        CHECK (from_status IN ('BOOKED', 'WAITING', 'WITH_DOCTOR', 'DONE', 'CANCELLED', 'NO_SHOW')),
    CONSTRAINT ck_appointment_event_to
        CHECK (to_status IN ('BOOKED', 'WAITING', 'WITH_DOCTOR', 'DONE', 'CANCELLED', 'NO_SHOW')),
    CONSTRAINT ck_appointment_event_visit CHECK (visit_id IS NULL OR to_status = 'DONE'),
    -- A visit closes one turn.
    CONSTRAINT ux_appointment_event_visit UNIQUE (visit_id)
);

CREATE INDEX ix_appointment_event_appointment ON appointment_event (appointment_id);

CREATE FUNCTION carepath_reject_appointment_event_mutation() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION '% is append-only: % is not allowed', TG_TABLE_NAME, TG_OP;
END
$$;

CREATE TRIGGER trg_appointment_event_append_only
    BEFORE UPDATE OR DELETE ON appointment_event
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_appointment_event_mutation();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT SELECT, INSERT ON appointment_event TO carepath_app;
        GRANT USAGE, SELECT ON SEQUENCE appointment_event_id_seq TO carepath_app;
    END IF;
END
$$;
