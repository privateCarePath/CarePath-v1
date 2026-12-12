#!/bin/sh
# Encrypted database backups.
#   backup.sh schedule   every day at CP_BACKUP_TIME (Cairo time), and at start if the last one is over a day old
#   backup.sh once       one backup now
# Each dump is encrypted with an age PUBLIC key (CP_BACKUP_RECIPIENT, post-quantum: age-keygen -pq). The private key is kept off the
# server, so a stolen server, disk or NAS does not expose patient data. Keeps 14 daily, 8 weekly, 12 monthly.
set -eu
set -o pipefail
: "${CP_BACKUP_RECIPIENT:?set CP_BACKUP_RECIPIENT (an age public key, age1...) in .env}"
export PGHOST="${PGHOST:-db}" PGUSER="${PGUSER:-carepath}" PGDATABASE="${PGDATABASE:-carepath_hospital}"
export TZ="${TZ:-Africa/Cairo}"
DIR="${CP_BACKUP_DIR:-/backups}"
AT="${CP_BACKUP_TIME:-02:30}"

prune() { # folder, how many to keep
  { ls -1t "$DIR/$1"/*.dump.age 2>/dev/null || true; } | tail -n +$(( $2 + 1 )) | while read -r f; do rm -f "$f" "$f.sha256"; done
}

once() {
  mkdir -p "$DIR/daily" "$DIR/weekly" "$DIR/monthly"
  name="carepath-$(date +%Y%m%d-%H%M%S).dump.age"
  out="$DIR/daily/$name"
  pg_dump --format=custom --compress=6 --no-owner | age -r "$CP_BACKUP_RECIPIENT" > "$out.part"
  [ -s "$out.part" ] || { rm -f "$out.part"; echo "BACKUP FAILED: empty file" >&2; return 1; }
  mv "$out.part" "$out"
  (cd "$DIR/daily" && sha256sum "$name" > "$name.sha256")
  [ "$(date +%u)" = 7 ] && cp "$out" "$out.sha256" "$DIR/weekly/"
  [ "$(date +%d)" = 01 ] && cp "$out" "$out.sha256" "$DIR/monthly/"
  prune daily "${CP_KEEP_DAILY:-14}"
  prune weekly "${CP_KEEP_WEEKLY:-8}"
  prune monthly "${CP_KEEP_MONTHLY:-12}"
  if [ -n "${CP_BACKUP_COPY_DIR:-}" ]; then # a second place: NAS share or an off-site mount inside Egypt
    mkdir -p "$CP_BACKUP_COPY_DIR" && cp "$out" "$out.sha256" "$CP_BACKUP_COPY_DIR/" || echo "WARNING: second copy failed" >&2
  fi
  date +%s > "$DIR/last-success"
  echo "backup ok: $out ($(du -h "$out" | cut -f1))"
}

schedule() {
  last=$(cat "$DIR/last-success" 2>/dev/null || echo 0)
  if [ $(( $(date +%s) - last )) -gt 93600 ]; then once || echo "BACKUP FAILED at start" >&2; fi
  while true; do
    now=$(date +%s)
    next=$(date -d "$(date +%Y-%m-%d) $AT" +%s)
    [ "$next" -le "$now" ] && next=$(( next + 86400 ))
    sleep $(( next - now ))
    once || echo "BACKUP FAILED $(date)" >&2
  done
}

case "${1:-schedule}" in
  once) once ;;
  schedule) schedule ;;
  *) echo "usage: backup.sh once|schedule" >&2; exit 2 ;;
esac
