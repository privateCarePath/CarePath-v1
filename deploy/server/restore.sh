#!/usr/bin/env bash
# Puts a backup in the place of the live database, for a damaged server or a new one:
#   ./restore.sh backups/carepath-20260101T021500Z.dump.gpg
#   ./restore.sh <file> --yes        # without the question
# The backup is restored next to the live database first, so a wrong passphrase, a cut-off
# file or a full disk changes nothing and the app keeps running. The app then stops for
# about a minute while the two change places. If it doesn't start on the restored database,
# they change back. Exit 0 means: everything runs, on the backup.
set -euo pipefail

file="${1:-}"
[ -f "$file" ] && file=$(realpath "$file")
cd "$(dirname "$0")"

[ -n "$file" ] && [ $# -le 2 ] && [ "${2:---yes}" = --yes ] || { echo "Use: ./restore.sh <backup file> [--yes]" >&2; exit 2; }
[ -f .env ] || { echo "No .env here. Copy it back from the password manager first." >&2; exit 1; }
set -a; . ./.env; set +a
: "${BACKUP_PASSPHRASE:?BACKUP_PASSPHRASE is empty in .env: copy .env back from the password manager}"
command -v gpg >/dev/null || { echo "gpg is not installed: apt-get install gnupg" >&2; exit 1; }
[ -f "$file" ] || { echo "There is no file $file" >&2; exit 1; }

live=carepath
new=carepath_restore
old=carepath_before_restore
stopped=no

decrypt() { gpg --batch --quiet --pinentry-mode loopback --decrypt --passphrase-fd 3 "$file" 3< <(printf '%s' "$BACKUP_PASSPHRASE"); }
psql() { docker compose exec -T -e PGOPTIONS='-c client_min_messages=warning' db psql -U carepath_owner -qAt -v ON_ERROR_STOP=1 "$@" </dev/null; }
exists() { [ "$(psql -d postgres -c "SELECT count(*) FROM pg_database WHERE datname = '$1'")" = 1 ]; }
hang_up() { psql -d postgres -c "SELECT count(pg_terminate_backend(pid)) FROM pg_stat_activity WHERE datname IN ('$live', '$new', '$old')" >/dev/null; }

# Whatever went wrong: the database from before is the live one again, and the app runs if it ran.
# Nothing stops this part, not even another Ctrl-C. What it does goes to restore.log, because the screen may be
# gone: with "./restore.sh ... | tee file", Ctrl-C ends tee too, and a command that writes to it would die.
put_back() {
  code=$?
  trap - EXIT; trap '' INT TERM HUP PIPE
  [ "$code" = 0 ] && exit 0
  set +e
  docker() { setsid -w docker "$@"; } # out of reach of the terminal's Ctrl-C
  exec 4>&2 >>restore.log 2>&1
  say() { echo "$*"; echo "$*" >&4 || echo "$*" >/dev/tty; }
  echo "--- $(date -u '+%F %H:%M UTC'), $file"
  say "The restore did not finish. Putting everything back: this can take some minutes."
  if ! docker compose up -d --wait db || ! kept=$(psql -d postgres -c "SELECT count(*) FROM pg_database WHERE datname = '$old'"); then
    say "The database server doesn't answer: see 'docker compose logs db'. Nothing was deleted."
    exit 1
  fi
  if [ "$kept" = 1 ]; then
    docker compose logs --tail 40 backend # why the app didn't start, if that was it
    docker compose stop backend web redis
    hang_up
    if ! psql -d postgres --single-transaction -c "ALTER DATABASE $live RENAME TO $new" -c "ALTER DATABASE $old RENAME TO $live"; then
      say "The app is stopped, and the database from before is kept as $old. Nothing was deleted: see \"Back to the database from before\" in README.md."
      exit 1
    fi
  fi
  psql -d postgres -c "DROP DATABASE IF EXISTS $new WITH (FORCE)"
  say "The database is the one from before."
  if [ "$stopped" = yes ] && ! { docker compose up -d --wait backend web && docker compose up -d; }; then
    say "But the app is NOT running. Try 'docker compose up -d', and see 'docker compose logs backend'."
  fi
  say "What happened is in restore.log."
  exit 1
}

# 1. The file: the passphrase opens it, and it is whole.
decrypt >/dev/null || { echo "This file can't be opened: the wrong BACKUP_PASSPHRASE, or a damaged file. Nothing was changed." >&2; exit 1; }

echo "Backup:  $file"
echo "Written: $(date -u -r "$file" '+%F %H:%M UTC'), $(du -h "$file" | cut -f1). The time in its name is when it was made."
echo "Everything recorded after it was made will be lost."
if [ "${2:-}" != --yes ]; then
  echo "If the live database still answers, run ./backup.sh first to keep a copy of it."
  read -r -p "Type restore to go on: " word || true
  [ "${word:-}" = restore ] || { echo "Stopped. Nothing was changed."; exit 1; }
fi

# 2. Next to the live database.
docker compose up -d --wait db
if exists "$old"; then
  echo "An earlier restore was cut off, and the database from before it is still here as $old." >&2
  echo "See \"Restoring for real\" in README.md. Nothing was changed." >&2
  exit 1
fi
trap put_back EXIT
trap 'exit 130' INT TERM HUP
trap '' PIPE # a closed screen is an error like any other, and goes through put_back

# Room for a second copy and for what Postgres writes meanwhile: a full disk would stop the live database too.
live_kb=0
if exists "$live"; then live_kb=$(( $(psql -d postgres -c "SELECT pg_database_size('$live')") / 1024 )); fi
need_kb=$(( live_kb * 2 )); file_kb=$(( $(stat -c %s "$file") / 1024 * 10 ))
[ "$file_kb" -gt "$need_kb" ] && need_kb=$file_kb
need_kb=$(( need_kb + 1024 * 1024 ))
free_kb=$(docker compose exec -T db df -Pk /var/lib/postgresql/data </dev/null | awk 'NR == 2 { print $4 }')
if [ "$free_kb" -lt "$need_kb" ]; then
  echo "Not enough disk: $(( need_kb / 1024 )) MB needed, $(( free_kb / 1024 )) MB free." >&2
  exit 1
fi

psql -d postgres -c "DROP DATABASE IF EXISTS $new WITH (FORCE)" -c "CREATE DATABASE $new"
psql -d postgres -c "REVOKE ALL ON DATABASE $new FROM PUBLIC" -c "GRANT CONNECT ON DATABASE $new TO carepath_app"
decrypt | docker compose exec -T db pg_restore -U carepath_owner -d "$new" --exit-on-error
if [ "$(psql -d "$new" -c 'SELECT count(*) FROM facility')" = 0 ] && exists "$live" \
    && [ "$(psql -d "$live" -c 'SELECT count(*) FROM facility' || echo 0)" != 0 ]; then
  echo "This backup has no clinic in it, and the live database has: it is the wrong file." >&2
  exit 1
fi
echo "In the backup: $(psql -d "$new" -c "SELECT count(*) || ' clinics, ' || (SELECT count(*) FROM patient) || ' patients, ' || (SELECT count(*) FROM visit) || ' visits' FROM facility")"

# 3. The two change places. Redis too: what it remembers belongs to the other database.
stopped=yes
docker compose stop backend web redis
hang_up
if exists "$live"; then
  psql -d postgres --single-transaction -c "ALTER DATABASE $live RENAME TO $old" -c "ALTER DATABASE $new RENAME TO $live"
else
  psql -d postgres -c "ALTER DATABASE $new RENAME TO $live"
fi

# 4. The app starts on it, and only then is the database from before deleted.
docker compose up -d --wait --wait-timeout 420 backend web
trap - EXIT INT TERM HUP
psql -d postgres -c "DROP DATABASE IF EXISTS $old WITH (FORCE)"
if ! docker compose up -d; then
  echo "Restored, and the app runs on the backup. But something beside it didn't start: see the error above." >&2
  echo "Nobody may be able to reach the app until 'docker compose up -d' works." >&2
  exit 1
fi
echo "Restored. The app runs on the backup."
