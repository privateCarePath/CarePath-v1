-- CarePath v1, review #7 (finding B1): V9 created platform_refresh_token without the
-- least-privilege grants every other table has, so the deployed application (which
-- connects as carepath_app) could not sign the operator in. V9 is merged, so the
-- grants come here. No DELETE, as everywhere else.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carepath_app') THEN
        GRANT SELECT, INSERT, UPDATE ON platform_refresh_token TO carepath_app;
        GRANT USAGE, SELECT ON SEQUENCE platform_refresh_token_id_seq TO carepath_app;
    END IF;
END
$$;
