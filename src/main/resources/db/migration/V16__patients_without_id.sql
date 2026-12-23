-- CarePath v1: patient files without an ID (EMG-1 to 4).
--
-- identifier_type 'NONE' is a file opened for someone whose ID isn't known yet. It
-- names no person: nothing stands in for "we don't know". Adding the ID sets the type
-- and the person together, and from then on the file is as complete as any other.
-- description only tells unknown patients apart, so a file with an ID has none.
--
-- main_patient_id links a file without an ID to the patient's own file at the same
-- clinic. Visits are append-only and stay where they were written; readers follow the
-- link. A linked file never has an ID and a main file always does, so links form no chain.
--
-- A visit can now belong to one patient, and after an undone link to another. So a visit is
-- reviewed once per patient, not once: a report belongs to the account that wrote it.

ALTER TABLE patient
    ALTER COLUMN person_id DROP NOT NULL,
    ALTER COLUMN full_name DROP NOT NULL,
    ALTER COLUMN normalized_full_name DROP NOT NULL,
    ALTER COLUMN phone DROP NOT NULL,
    ADD COLUMN description VARCHAR(200),
    ADD COLUMN main_patient_id BIGINT,
    DROP CONSTRAINT ck_patient_identifier_type,
    ADD CONSTRAINT ck_patient_identifier_type CHECK (identifier_type IN ('NATIONAL_ID', 'PASSPORT', 'NONE')),
    ADD CONSTRAINT ck_patient_person CHECK ((identifier_type = 'NONE') = (person_id IS NULL)),
    ADD CONSTRAINT ck_patient_name_key CHECK ((full_name IS NULL) = (normalized_full_name IS NULL)),
    ADD CONSTRAINT ck_patient_with_id CHECK (identifier_type = 'NONE'
        OR (full_name IS NOT NULL AND phone IS NOT NULL AND description IS NULL AND main_patient_id IS NULL)),
    ADD CONSTRAINT ux_patient_facility_id UNIQUE (facility_id, id);

ALTER TABLE patient
    ADD CONSTRAINT fk_patient_main FOREIGN KEY (facility_id, main_patient_id) REFERENCES patient (facility_id, id);

-- The clinic's waiting list, newest first.
CREATE INDEX ix_patient_waiting ON patient (facility_id, created_at DESC, id DESC)
    WHERE identifier_type = 'NONE' AND main_patient_id IS NULL;
CREATE INDEX ix_patient_main ON patient (main_patient_id) WHERE main_patient_id IS NOT NULL;

ALTER TABLE visit_review
    DROP CONSTRAINT ux_visit_review_visit,
    ADD CONSTRAINT ux_visit_review_visit_account UNIQUE (visit_id, created_by_account_id);
