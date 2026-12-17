-- V8: one live clinic per licence number (disadvantage #3, spec
-- 2026-12-17-clinic-verification-checks-design.md).
--
-- The licence is shown as typed (trimmed, digits in ASCII) and compared by a key
-- that also drops whitespace and dashes and ignores case. The key's one definition
-- is carepath_license_key(); the application queries through it too, so the rule
-- cannot drift between Java and SQL.
--
-- A REJECTED clinic does not hold its key: a rejected clinic is onboarded again.
-- If two live clinics already share a key, the index build fails on purpose:
-- which one is real is the operator's call, not the migration's.

UPDATE facility
SET license_number = NULLIF(btrim(translate(license_number,
        '٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹', '01234567890123456789')), '')
WHERE license_number IS NOT NULL;

CREATE FUNCTION carepath_license_key(licence text) RETURNS text
    LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE AS
$$
SELECT upper(regexp_replace(translate(licence, '٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹', '01234567890123456789'),
                            '[[:space:]-]', '', 'g'))
$$;

ALTER TABLE facility
    ADD COLUMN license_key VARCHAR(100) GENERATED ALWAYS AS (carepath_license_key(license_number)) STORED;

CREATE UNIQUE INDEX ux_facility_license_key_live
    ON facility (license_key)
    WHERE license_key IS NOT NULL AND verification_status IN ('PENDING', 'VERIFIED', 'SUSPENDED');
