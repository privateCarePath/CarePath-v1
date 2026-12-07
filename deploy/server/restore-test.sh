#!/usr/bin/env bash
# Proves a backup can be restored, without touching the live database: decrypts it,
# restores it into a scratch database, counts a few tables, then drops the scratch
# database. Run it after the first backup and then once a month.
#   ./restore-test.sh                      # newest backup
#   ./restore-test.sh backups/carepath-....dump.gpg
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a

file="${1:-$(ls -1t backups/carepath-*.dump.gpg 2>/dev/null | head -n1)}"
[ -n "$file" ] && [ -f "$file" ] || { echo "No backup file found." >&2; exit 1; }
scratch=carepath_restore_test
psql() { docker compose exec -T -e PGOPTIONS='-c client_min_messages=warning' db psql -U carepath_owner -v ON_ERROR_STOP=1 "$@"; }

psql -d postgres -qc "DROP DATABASE IF EXISTS ${scratch};" -c "CREATE DATABASE ${scratch};"
trap 'psql -d postgres -qc "DROP DATABASE IF EXISTS '"${scratch}"';"' EXIT

gpg --batch --quiet --pinentry-mode loopback --decrypt \
    --passphrase-fd 3 "$file" 3< <(printf '%s' "$BACKUP_PASSPHRASE") \
  | docker compose exec -T db pg_restore -U carepath_owner -d "$scratch" --exit-on-error

echo "Restored $file into a scratch database:"
psql -d "$scratch" -c "SELECT
    (SELECT max(version) FROM flyway_schema_history WHERE success) AS schema_version,
    (SELECT count(*) FROM facility)  AS facilities,
    (SELECT count(*) FROM app_user)  AS users,
    (SELECT count(*) FROM person)    AS persons;"
echo "Restore test passed. (The scratch database is dropped now.)"
