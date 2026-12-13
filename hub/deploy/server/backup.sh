#!/usr/bin/env bash
# Encrypted database backup. Run it nightly from cron on the server, e.g.:
#   15 2 * * *  /opt/carepath/deploy/server/backup.sh >> /var/log/carepath-backup.log 2>&1
# Writes backups/carepath-<UTC time>.dump.gpg (pg_dump custom format, AES-256 with
# BACKUP_PASSPHRASE), deletes local copies older than BACKUP_KEEP_DAYS, and copies the
# new file off the server when BACKUP_RCLONE_REMOTE is set. Needs docker, gpg
# (and rclone for the off-server copy).
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a
: "${BACKUP_PASSPHRASE:?BACKUP_PASSPHRASE is empty: run gen-secrets.sh}"

mkdir -p backups && chmod 700 backups
stamp="$(date -u +%Y%m%dT%H%M%SZ)"
out="backups/carepath-${stamp}.dump.gpg"

# pipefail: a failed pg_dump fails the whole backup instead of leaving a short file.
docker compose exec -T db pg_dump -U carepath_owner -d carepath -Fc \
  | gpg --batch --yes --quiet --pinentry-mode loopback --symmetric --cipher-algo AES256 \
        --passphrase-fd 3 -o "${out}.partial" 3< <(printf '%s' "$BACKUP_PASSPHRASE")
mv "${out}.partial" "$out"
chmod 600 "$out"
echo "$(date -u +%FT%TZ) backup written: $out ($(du -h "$out" | cut -f1))"

find backups -name 'carepath-*.dump.gpg' -mtime +"${BACKUP_KEEP_DAYS:-14}" -delete

if [ -n "${BACKUP_RCLONE_REMOTE:-}" ]; then
  rclone copy "$out" "$BACKUP_RCLONE_REMOTE"
  echo "$(date -u +%FT%TZ) copied to $BACKUP_RCLONE_REMOTE"
fi
