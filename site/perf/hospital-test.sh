#!/usr/bin/env bash
# Load test on the real hospital server, before go-live. Run on the server, from the CarePath folder.
#   perf/hospital-test.sh prepare     fill the TEST install with a year of data and 1,000 staff accounts, start measuring
#   (then run k6 from a laptop on the hospital network: see docs/load-test.md)
#   perf/hospital-test.sh finish      stop measuring, check the data, print the report
#   perf/hospital-test.sh wipe        delete everything (database included) so the real install starts clean
# Only on a fresh test install: prepare refuses if the database already has any patient.
set -euo pipefail
cd "$(dirname "$0")/.."
psql_db() { docker compose exec -T db psql -U carepath -d carepath_hospital "$@"; }

case "${1:-}" in
  prepare)
    have=$(psql_db -tA -c "select count(*) from patients" | tr -d '[:space:]')
    if [ "${have:-1}" != 0 ]; then
      echo "This database already has patients ($have). Load tests only run on a fresh, empty test install." >&2; exit 1
    fi
    read -rsp "Password for the 1,000 test accounts (you will give it to k6): " pw; echo
    [ ${#pw} -ge 10 ] || { echo "Use at least 10 characters." >&2; exit 1; }
    psql_db -v pw="$pw" < perf/seed.sql
    date -u +%FT%TZ > perf/.test-start
    nohup perf/watch.sh perf/resources.csv > /dev/null 2>&1 & echo $! > perf/.watch.pid
    echo
    echo "Ready. Measuring the server in the background."
    echo "Make sure .env has CP_LOGINS_PER_MINUTE=600 for the test (all test users come from one laptop),"
    echo "then: docker compose up -d backend"
    echo "Now run k6 from a laptop on the hospital network (docs/load-test.md), then: perf/hospital-test.sh finish"
    ;;
  finish)
    [ -f perf/.watch.pid ] && kill "$(cat perf/.watch.pid)" 2>/dev/null || true
    rm -f perf/.watch.pid
    since=$(cat perf/.test-start)
    psql_db -v since="$since" < perf/integrity.sql | tee perf/integrity.txt || status=$?
    python3 perf/watch-summary.py perf/resources.csv | tee perf/resources.md
    echo
    echo "Keep perf/resources.md, perf/integrity.txt and the report.md k6 wrote on the laptop."
    echo "When done: remove CP_LOGINS_PER_MINUTE from .env and run perf/hospital-test.sh wipe"
    exit "${status:-0}"
    ;;
  wipe)
    read -rp "This deletes the whole database of this install. Type WIPE to go on: " ok
    [ "$ok" = WIPE ] || exit 1
    docker compose down -v
    rm -f perf/.test-start perf/resources.csv
    echo "Wiped. Start fresh with docs/go-live.md (Start, then First run)."
    ;;
  *)
    sed -n '2,8p' "$0"; exit 1 ;;
esac
