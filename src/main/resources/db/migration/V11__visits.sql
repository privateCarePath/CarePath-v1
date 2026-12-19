-- CarePath v1 phase A5: visits (legacy V3, minus the companion columns dropped
-- by D3).
--
-- A visit is clinical evidence and is append-only (VIS-R1, VIS-R2). A
-- correction is a new row that names the row it corrects (amends_visit_id) and
-- says why (amendment_reason). Retiring a wrong entry is one voided_visit row;
-- the visit row itself is never touched. Both tables refuse UPDATE and DELETE
-- by trigger, and carepath_app gets SELECT and INSERT only.

CREATE TABLE visit (
    id                        BIGSERIAL    PRIMARY KEY,
    facility_id               BIGINT       NOT NULL REFERENCES facility (id),
    patient_id                BIGINT       NOT NULL REFERENCES patient (id),
    doctor_id                 BIGINT       NOT NULL REFERENCES app_user (id),
    department_id             BIGINT       REFERENCES department (id),
    visit_datetime            TIMESTAMPTZ  NOT NULL,
    diagnosis                 TEXT,
    notes                     TEXT,
    doctor_specialty_snapshot VARCHAR(100),
    amends_visit_id           BIGINT       REFERENCES visit (id),
    amendment_reason          TEXT,
    patient_visible           BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at                TIMESTAMPTZ  NOT NULL DEFAULT now(),

    -- A correction always says why, and only a correction carries a reason
    -- (the checklist's §7.4 gap: legacy enforced this in the API only).
    CONSTRAINT ck_visit_amendment_reason
        CHECK ((amends_visit_id IS NULL) = (amendment_reason IS NULL)),
    CONSTRAINT ck_visit_amendment_reason_blank
        CHECK (amendment_reason IS NULL OR btrim(amendment_reason) <> '')
);

CREATE INDEX ix_visit_patient_datetime ON visit (patient_id, visit_datetime DESC);
-- The history nests corrections under their target by this column (§7.4 gap).
CREATE INDEX ix_visit_amends ON visit (amends_visit_id);

CREATE TABLE voided_visit (
    id          BIGSERIAL   PRIMARY KEY,
    facility_id BIGINT      NOT NULL REFERENCES facility (id),
    visit_id    BIGINT      NOT NULL REFERENCES visit (id),
    voided_by   BIGINT      NOT NULL REFERENCES app_user (id),
    reason      TEXT        NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT ck_voided_visit_reason CHECK (btrim(reason) <> ''),
    -- A visit is voided at most once (VIS-R9).
    CONSTRAINT ux_voided_visit_visit UNIQUE (visit_id)
);

CREATE INDEX ix_voided_visit_facility ON voided_visit (facility_id);

CREATE FUNCTION carepath_reject_visit_mutation() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION '% is append-only: % is not allowed', TG_TABLE_NAME, TG_OP;
END
$$;

CREATE TRIGGER trg_visit_no_update
    BEFORE UPDATE ON visit
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_visit_mutation();
CREATE TRIGGER trg_visit_no_delete
    BEFORE DELETE ON visit
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_visit_mutation();
CREATE TRIGGER trg_voided_visit_no_update
    BEFORE UPDATE ON voided_visit
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_visit_mutation();
CREATE TRIGGER trg_voided_visit_no_delete
    BEFORE DELETE ON voided_visit
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_visit_mutation();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT SELECT, INSERT ON visit, voided_visit TO carepath_app;
        GRANT USAGE, SELECT ON SEQUENCE visit_id_seq, voided_visit_id_seq TO carepath_app;
    END IF;
END
$$;
