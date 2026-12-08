-- CarePath v1: keep national IDs only as the one-way fingerprint (D17).
--
-- The physical ID card is checked against person.national_id_hash
-- (HMAC-SHA256 with NATIONAL_ID_PEPPER, D9); nothing reads the number back.
-- So the copy that could be turned back into the number goes, with the two
-- columns that only existed to show parts of it:
--   national_id_enc     AES-256-GCM ciphertext (ID-R5, not ported)
--   national_id_masked  display copy of the last four digits (ID-R6)
--   birth_governorate   derived from digits 8-9; nothing needs it kept
-- date_of_birth and gender stay: they are derived once, at verification.
--
-- No row holds a value yet (A1 never writes these columns), so the drop loses
-- nothing. No grant changes: carepath_app keeps its grants on person.

ALTER TABLE person
    DROP COLUMN national_id_enc,
    DROP COLUMN national_id_masked,
    DROP COLUMN birth_governorate;
