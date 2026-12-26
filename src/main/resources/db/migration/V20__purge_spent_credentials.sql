-- CarePath v1, A11: spent sign-in rows are deleted each night (REL-9).
--
-- The app's database user can delete nothing, and still can't. This one function runs as
-- the owner, takes no arguments, and deletes exactly these rows:
--   sessions  staff, operator and patient refresh tokens, 30 days after they end
--   links     emailed reset links, 30 days after they end; an administrator's or the desk's
--             links the same, but only once used or replaced: the staff and patient pages
--             show an open one as expired, however old it is
--   lockouts  counts of wrong passwords, 7 days after the last one, never while a lock runs;
--             and the empty rows that a good sign-in leaves
-- None of them holds patient data.

CREATE FUNCTION purge_spent_credentials(OUT sessions BIGINT, OUT links BIGINT, OUT lockouts BIGINT)
    RETURNS SETOF RECORD
    LANGUAGE sql
    VOLATILE
    SECURITY DEFINER
    SET search_path = public, pg_temp
AS $$
    WITH staff_session AS (
        DELETE FROM refresh_token WHERE expires_at < now() - interval '30 days' RETURNING 1
    ), operator_session AS (
        DELETE FROM platform_refresh_token WHERE expires_at < now() - interval '30 days' RETURNING 1
    ), patient_session AS (
        DELETE FROM patient_refresh_token WHERE expires_at < now() - interval '30 days' RETURNING 1
    ), staff_link AS (
        DELETE FROM invite_token
         WHERE expires_at < now() - interval '30 days' AND (used_at IS NOT NULL OR superseded_at IS NOT NULL)
        RETURNING 1
    ), patient_link AS (
        DELETE FROM patient_setup_token
         WHERE expires_at < now() - interval '30 days' AND (used_at IS NOT NULL OR superseded_at IS NOT NULL)
        RETURNING 1
    ), reset_link AS (
        DELETE FROM password_reset_link WHERE expires_at < now() - interval '30 days' RETURNING 1
    ), lockout AS (
        DELETE FROM login_attempt
         WHERE (last_failure_at IS NULL OR last_failure_at < now() - interval '7 days')
           AND (locked_until IS NULL OR locked_until <= now())
        RETURNING 1
    )
    SELECT (SELECT count(*) FROM staff_session) + (SELECT count(*) FROM operator_session)
               + (SELECT count(*) FROM patient_session),
           (SELECT count(*) FROM staff_link) + (SELECT count(*) FROM patient_link)
               + (SELECT count(*) FROM reset_link),
           (SELECT count(*) FROM lockout);
$$;

REVOKE ALL ON FUNCTION purge_spent_credentials() FROM PUBLIC;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT EXECUTE ON FUNCTION purge_spent_credentials() TO carepath_app;
    END IF;
END
$$;
