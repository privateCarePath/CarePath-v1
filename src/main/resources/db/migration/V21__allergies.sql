-- CarePath v1: a patient's allergies, one line each (design 2026-12-27).
--
-- allergy_entry holds what a doctor or nurse wrote: an allergy, or that the patient says they have
-- none. allergy_entry_end holds what ended an entry: a correction (replaced_by names the new line) or
-- a removal, always with a reason. Both are append-only like visits: UPDATE and DELETE are refused by
-- trigger, and carepath_app gets SELECT and INSERT only.
--
-- The composite keys keep an entry, its patient, its end and its replacement in one clinic.

CREATE TABLE allergy_entry (
    id          BIGSERIAL    PRIMARY KEY,
    facility_id BIGINT       NOT NULL REFERENCES facility (id),
    patient_id  BIGINT       NOT NULL,
    kind        VARCHAR(10)  NOT NULL,
    substance   VARCHAR(200),
    reaction    VARCHAR(500),
    recorded_by BIGINT       NOT NULL REFERENCES app_user (id),
    recorded_as VARCHAR(20)  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT fk_allergy_entry_patient FOREIGN KEY (facility_id, patient_id) REFERENCES patient (facility_id, id),
    CONSTRAINT ux_allergy_entry_facility_id UNIQUE (facility_id, id),
    CONSTRAINT ck_allergy_entry_kind CHECK (kind IN ('ALLERGY', 'NONE_KNOWN')),
    -- An allergy names what it is to; "none known" names nothing.
    CONSTRAINT ck_allergy_entry_substance CHECK (CASE kind
        WHEN 'ALLERGY' THEN substance IS NOT NULL AND btrim(substance) <> ''
        WHEN 'NONE_KNOWN' THEN substance IS NULL AND reaction IS NULL
        ELSE TRUE END),
    CONSTRAINT ck_allergy_entry_recorded_as CHECK (recorded_as IN ('DOCTOR', 'NURSE'))
);

CREATE INDEX ix_allergy_entry_patient ON allergy_entry (patient_id);

CREATE TABLE allergy_entry_end (
    id          BIGSERIAL     PRIMARY KEY,
    facility_id BIGINT        NOT NULL REFERENCES facility (id),
    entry_id    BIGINT        NOT NULL,
    ended_by    BIGINT        NOT NULL REFERENCES app_user (id),
    reason      VARCHAR(1000) NOT NULL,
    replaced_by BIGINT,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),

    CONSTRAINT fk_allergy_entry_end_entry FOREIGN KEY (facility_id, entry_id)
        REFERENCES allergy_entry (facility_id, id),
    CONSTRAINT fk_allergy_entry_end_replaced_by FOREIGN KEY (facility_id, replaced_by)
        REFERENCES allergy_entry (facility_id, id),
    CONSTRAINT ck_allergy_entry_end_reason CHECK (btrim(reason) <> ''),
    CONSTRAINT ck_allergy_entry_end_replaced_by CHECK (replaced_by <> entry_id),
    -- A line ends at most once, and a new line replaces at most one.
    CONSTRAINT ux_allergy_entry_end_entry UNIQUE (entry_id),
    CONSTRAINT ux_allergy_entry_end_replaced_by UNIQUE (replaced_by)
);

CREATE FUNCTION carepath_reject_allergy_mutation() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION '% is append-only: % is not allowed', TG_TABLE_NAME, TG_OP;
END
$$;

CREATE TRIGGER trg_allergy_entry_append_only
    BEFORE UPDATE OR DELETE ON allergy_entry
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_allergy_mutation();
CREATE TRIGGER trg_allergy_entry_end_append_only
    BEFORE UPDATE OR DELETE ON allergy_entry_end
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_allergy_mutation();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT SELECT, INSERT ON allergy_entry, allergy_entry_end TO carepath_app;
        GRANT USAGE, SELECT ON SEQUENCE allergy_entry_id_seq, allergy_entry_end_id_seq TO carepath_app;
    END IF;
END
$$;
