-- Runs before Flyway so the conditional carepath_app grants in the migrations apply.
CREATE ROLE carepath_app NOLOGIN;
-- A login that holds only carepath_app's grants, as the deployed application does
-- (deploy/server/docker-compose.yml). AppRoleIntegrationTest runs the application as it.
CREATE ROLE carepath_app_it LOGIN PASSWORD 'it-app-role-password' IN ROLE carepath_app;
