-- Runs before Flyway so the conditional carepath_app grants in the migrations apply.
CREATE ROLE carepath_app NOLOGIN;
