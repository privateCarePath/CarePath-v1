#!/bin/sh
# Restore an encrypted backup.
#   restore.sh <backup.dump.age> <age-identity-file>                 into a scratch database "restore_check"
#   restore.sh <backup.dump.age> <age-identity-file> carepath_hospital   into the live database, only if it is empty
# Prints the schema version and row counts so the restore can be checked against the live system.
set -eu
set -o pipefail
[ $# -ge 2 ] || { echo "usage: restore.sh <backup.dump.age> <identity-file> [target-db]" >&2; exit 2; }
file=$1; identity=$2; target=${3:-restore_check}
export PGHOST="${PGHOST:-db}" PGUSER="${PGUSER:-carepath}"
live="${PGDATABASE:-carepath_hospital}"

if [ -f "$file.sha256" ]; then (cd "$(dirname "$file")" && sha256sum -c "$(basename "$file").sha256") || { echo "checksum mismatch" >&2; exit 1; }; fi

if [ "$target" = "$live" ]; then
  tables=$(psql -d "$live" -tAc "select count(*) from information_schema.tables where table_schema = 'public'")
  [ "$tables" = 0 ] || { echo "refusing: $live is not empty ($tables tables). Restore into a scratch database, or recreate $live first." >&2; exit 1; }
else
  dropdb --if-exists "$target"
  createdb "$target"
fi

age -d -i "$identity" "$file" | pg_restore --no-owner --exit-on-error -d "$target"

psql -d "$target" -tA -F ' ' -c "select 'schema_version', max(version::int) from flyway_schema_history where success" \
  -c "select 'hospitals', count(*) from hospitals" -c "select 'patients', count(*) from patients" \
  -c "select 'admissions', count(*) from admissions" -c "select 'account_charges', count(*) from account_charges" \
  -c "select 'payments', count(*) from payments" -c "select 'prescriptions', count(*) from prescriptions"
echo "restored into $target"
