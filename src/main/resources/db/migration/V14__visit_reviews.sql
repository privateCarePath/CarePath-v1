-- CarePath v1 phase A6: a patient reviews a visit (legacy visit_reviews and
-- visit_review_responses; person_id is dropped, the portal account names the person).
--
-- A patient confirms a visit or reports it with a reason (REV-4), once per visit
-- version. The clinic answers with rows of its own. Both tables are append-only:
-- they refuse UPDATE and DELETE by trigger, and carepath_app gets SELECT and
-- INSERT only.

CREATE TABLE visit_review (
    id                    BIGSERIAL   PRIMARY KEY,
    facility_id           BIGINT      NOT NULL REFERENCES facility (id),
    visit_id              BIGINT      NOT NULL REFERENCES visit (id),
    state                 VARCHAR(20) NOT NULL,
    dispute_reason        VARCHAR(40),
    dispute_detail        TEXT,
    created_by_account_id BIGINT      NOT NULL REFERENCES patient_account (id),
    created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT ck_visit_review_state CHECK (state IN ('CONFIRMED', 'DISPUTED')),
    -- A confirmation has no reason or words; a report has a reason, and OTHER has
    -- words. The IS NOT NULL tests are needed: a CHECK that comes to NULL passes.
    CONSTRAINT ck_visit_review_reason CHECK (
        (state = 'CONFIRMED' AND dispute_reason IS NULL AND dispute_detail IS NULL)
        OR (state = 'DISPUTED'
            AND dispute_reason IS NOT NULL
            AND dispute_reason IN
                ('I_DID_NOT_ATTEND', 'ATTENDED_BUT_CONTENT_WRONG', 'NOT_THIS_DOCTOR', 'OTHER')
            AND (dispute_detail IS NULL OR btrim(dispute_detail) <> '')
            AND (dispute_reason <> 'OTHER' OR dispute_detail IS NOT NULL))),
    CONSTRAINT ux_visit_review_visit UNIQUE (visit_id)
);

CREATE INDEX ix_visit_review_facility ON visit_review (facility_id, created_at DESC);

CREATE TABLE visit_review_response (
    id                  BIGSERIAL   PRIMARY KEY,
    facility_id         BIGINT      NOT NULL REFERENCES facility (id),
    visit_review_id     BIGINT      NOT NULL REFERENCES visit_review (id),
    responding_staff_id BIGINT      NOT NULL REFERENCES app_user (id),
    responded_as        VARCHAR(20) NOT NULL,
    kind                VARCHAR(20) NOT NULL,
    body                TEXT        NOT NULL,
    -- The correction that gave this answer: once it is voided, the answer no longer counts (REV-5).
    correction_visit_id BIGINT      REFERENCES visit (id),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT ck_visit_review_response_responded_as CHECK (responded_as IN ('ADMIN', 'DOCTOR')),
    CONSTRAINT ck_visit_review_response_kind CHECK (kind IN ('REPLY', 'CORRECTION', 'WITHDRAWAL')),
    CONSTRAINT ck_visit_review_response_body CHECK (btrim(body) <> ''),
    CONSTRAINT ck_visit_review_response_correction CHECK (
        (kind = 'CORRECTION') = (correction_visit_id IS NOT NULL))
);

CREATE INDEX ix_visit_review_response_review ON visit_review_response (visit_review_id, id);

CREATE TRIGGER trg_visit_review_no_update
    BEFORE UPDATE ON visit_review
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_visit_mutation();
CREATE TRIGGER trg_visit_review_no_delete
    BEFORE DELETE ON visit_review
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_visit_mutation();
CREATE TRIGGER trg_visit_review_response_no_update
    BEFORE UPDATE ON visit_review_response
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_visit_mutation();
CREATE TRIGGER trg_visit_review_response_no_delete
    BEFORE DELETE ON visit_review_response
    FOR EACH ROW EXECUTE FUNCTION carepath_reject_visit_mutation();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT SELECT, INSERT ON visit_review, visit_review_response TO carepath_app;
        GRANT USAGE, SELECT ON SEQUENCE visit_review_id_seq, visit_review_response_id_seq TO carepath_app;
    END IF;
END
$$;
