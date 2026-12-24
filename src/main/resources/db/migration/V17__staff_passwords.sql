-- CarePath v1: staff passwords (STP-5 to 13).
--
-- credential_version goes up with every password set. Access and refresh tokens carry the
-- version they were given for, so a new password ends every older session, including one that
-- was being renewed at that moment. Existing sessions carry 0, as every login does here.
--
-- A one-time link is an invite or a password link for a person who already works here. It
-- keeps who made it; the login keeps who made the link behind its last password, if any.

ALTER TABLE app_user
    ADD COLUMN credential_version INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN password_changed_at TIMESTAMPTZ,
    ADD COLUMN password_link_by BIGINT REFERENCES app_user (id);

ALTER TABLE refresh_token
    ADD COLUMN credential_version INTEGER NOT NULL DEFAULT 0;

ALTER TABLE invite_token
    ADD COLUMN purpose VARCHAR(10) NOT NULL DEFAULT 'INVITE',
    ADD COLUMN issued_by BIGINT REFERENCES app_user (id),
    ADD CONSTRAINT ck_invite_token_purpose CHECK (purpose IN ('INVITE', 'PASSWORD'));

-- How many visits a staff member recorded, and when the last one was.
CREATE INDEX ix_visit_doctor ON visit (doctor_id, visit_datetime DESC) WHERE amends_visit_id IS NULL;
