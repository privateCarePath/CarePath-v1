-- CarePath v1: one row per check of a physical national-ID card (D17).
--
-- Insert-only: carepath_app gets SELECT and INSERT, never UPDATE or DELETE, so
-- the history of who checked whom, where and with what outcome cannot be edited.
-- A person is verified while their newest row is VERIFIED; a REVOKED row undoes
-- it and a later VERIFIED row restores it.
--
-- No column holds the number, any part of it, or an image of the card:
--   method        CLINIC: typed at the desk (now). PHOTO: a provider's check (later).
--   facility_id   where the card was checked (CLINIC); null for PHOTO.
--   staff_role_id who checked or revoked (CLINIC); null for PHOTO.
--   provider_ref  the provider's own check id (PHOTO), never a document.
--
-- Not tenant-scoped, like person: verification belongs to the person, and every
-- clinic the person visits sees the same status.

CREATE TABLE identity_verification (
    id            BIGSERIAL   PRIMARY KEY,
    person_id     BIGINT      NOT NULL REFERENCES person (id),
    method        VARCHAR(10) NOT NULL,
    outcome       VARCHAR(10) NOT NULL,
    facility_id   BIGINT      REFERENCES facility (id),
    staff_role_id BIGINT      REFERENCES staff_role (id),
    provider_ref  VARCHAR(100),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT ck_identity_verification_method CHECK (method IN ('CLINIC', 'PHOTO')),
    CONSTRAINT ck_identity_verification_outcome
        CHECK (outcome IN ('VERIFIED', 'MISMATCH', 'IN_USE', 'REVOKED')),
    CONSTRAINT ck_identity_verification_clinic_actor CHECK (
        method <> 'CLINIC' OR (facility_id IS NOT NULL AND staff_role_id IS NOT NULL))
);

-- "Newest row for this person" is the status read on every patient screen.
CREATE INDEX ix_identity_verification_person
    ON identity_verification (person_id, created_at DESC, id DESC);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT SELECT, INSERT ON identity_verification TO carepath_app;
        GRANT USAGE, SELECT ON SEQUENCE identity_verification_id_seq TO carepath_app;
    END IF;
END
$$;
