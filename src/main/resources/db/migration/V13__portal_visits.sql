-- CarePath v1 phase A7, PR 2: patients read their visits in the portal.
--
-- 1. An access_log row says which portal account read the file (POR-11). No foreign key,
--    like the table's other ids: a row outlives anything it names.
-- 2. Portal access given so far ends. Until now the reception desk saw the patient's
--    one-time link, so whoever sat there could have opened it, and the account it made
--    would now show visits that only doctors may read. From this version a doctor gives
--    the link. Accounts and passwords stay: a patient signs in from a doctor's link and
--    the clinic is back.
-- 3. Every portal session ends too. One may be open in the browser at the desk, and it would
--    show the visits as soon as the patient used a doctor's link. Used rows are ended as well,
--    or an old browser coming back would count as a stolen session and end the patient's new
--    one. The credential version ends the access tokens that are still in their 15 minutes.
--
-- No new table or sequence, so no new grants.

ALTER TABLE access_log ADD COLUMN patient_account_id BIGINT;

ALTER TABLE access_log ADD CONSTRAINT ck_access_log_patient_account
    CHECK ((actor_type = 'PATIENT') = (patient_account_id IS NOT NULL));

UPDATE patient_setup_token SET superseded_at = now()
WHERE used_at IS NULL AND superseded_at IS NULL;

UPDATE patient_account_link SET unlinked_at = now(), unlink_reason = 'Links are now given by a doctor'
WHERE unlinked_at IS NULL;

UPDATE patient_refresh_token SET revoked_at = now(), revoked_reason = 'Links are now given by a doctor'
WHERE revoked_at IS NULL;

UPDATE patient_account SET credential_version = credential_version + 1;
