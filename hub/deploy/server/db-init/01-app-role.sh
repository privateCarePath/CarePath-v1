#!/bin/bash
# Runs once, when the Postgres volume is first created (docker-entrypoint-initdb.d).
# Creates carepath_app, the login role the backend uses at runtime. Flyway runs as
# the owner (POSTGRES_USER), and every migration grants carepath_app only what it
# needs (SELECT/INSERT/UPDATE, no DELETE), so the app cannot drop or rewrite tables.
set -euo pipefail
: "${APP_DB_PASSWORD:?APP_DB_PASSWORD must be set}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
     -v app_password="$APP_DB_PASSWORD" -v db="$POSTGRES_DB" <<'SQL'
CREATE ROLE carepath_app LOGIN PASSWORD :'app_password';
REVOKE ALL ON DATABASE :"db" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"db" TO carepath_app;
SQL
