-- CarePath v1 phase A7, PR 2: patients read their visits in the portal.
--
-- 1. An access_log row says which portal account read the file (POR-11). No foreign key,
--    like the table's other ids: a row outlives anything it names.
-- 2. Portal access given so far ends. Until now the reception desk saw the patient's
--    one-time link, so whoever sat there could have opened it, and the account it made
--    would now show visits that only doctors may read. From this version a doctor gives
--    the link. Accounts and passwords stay: a patient signs in from a doctor's link and
--    the clinic is back.
--
-- No new table or sequence, so no new grants.

ALTER TABLE access_log ADD COLUMN patient_account_id BIGINT;

ALTER TABLE access_log ADD CONSTRAINT ck_access_log_patient_account
    CHECK ((actor_type = 'PATIENT') = (patient_account_id IS NOT NULL));

UPDATE patient_setup_token SET superseded_at = now()
WHERE used_at IS NULL AND superseded_at IS NULL;

UPDATE patient_account_link SET unlinked_at = now(), unlink_reason = 'Links are now given by a doctor'
WHERE unlinked_at IS NULL;
