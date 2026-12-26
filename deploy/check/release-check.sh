#!/usr/bin/env bash
# Tries the whole product before a release, on a fresh copy of the real setup with made-up people:
#   1. starts everything, and goes through the product by its API (journey.py)
#   2. backs up, deletes the database's disk, restores with restore.sh, and reads the same data back
#   3. attacks it with ZAP (zap.yaml), with every user signed in
#
#   ./release-check.sh               # all of it, about 15 minutes
#   ./release-check.sh --no-attack   # 1 and 2, about 5 minutes
#   ... --no-build                   # with the images carepath-backend:check and carepath-web:check as they are
#
# Exit 0 only if every part passed. It never runs next to a live setup: it stops if deploy/server has an .env or
# backups, or if anything of the project "carepath" is on this machine. What it makes, it removes at the end.
# Needs docker, gpg, openssl, curl and python3.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
server="$(cd "$here/../server" && pwd)"
contract="$here/../../docs/api/contract.txt"
attack=yes
build=--build
for option in "$@"; do
  case "$option" in
    --no-attack) attack=no ;;
    --no-build) build=--no-build ;;
    *) echo "Use: ./release-check.sh [--no-attack] [--no-build]" >&2; exit 2 ;;
  esac
done

# --- Not next to a live setup -------------------------------------------------------------------
marker="# Made by release-check.sh for a check. Nothing here is real."
refuse() { echo "The release check did not start: $1" >&2; exit 3; }
if [ -e "$server/.env" ]; then
  if [ "$(head -n 1 "$server/.env")" = "$marker" ]; then
    refuse "an earlier check was cut off. See \"A check that was cut off\" in deploy/check/README.md."
  fi
  refuse "deploy/server/.env exists, so this may be a live server. Run it on another machine, or under Actions on GitHub."
fi
[ ! -e "$server/backups" ] || refuse "deploy/server/backups exists, so this may be a live server."
for kind in "ps -a" "network ls"; do
  # shellcheck disable=SC2086
  found="$(docker $kind -q --filter label=com.docker.compose.project=carepath)"
  [ -z "$found" ] || refuse "CarePath is already on this machine (docker $kind)."
done

# --- Its own project, settings and folder ---------------------------------------------------------
export COMPOSE_PROJECT_NAME=carepath-check
export COMPOSE_PROGRESS=quiet
export COMPOSE_FILE="$server/docker-compose.yml:$here/docker-compose.check.yml"
work="$(mktemp -d)"
report="$here/report"
export CHECK_WORK="$work/zap"
mkdir "$CHECK_WORK"
chmod 777 "$CHECK_WORK" # ZAP writes its report there, as another user
passed=()
part="Start"

finish() {
  code=$?
  trap - EXIT; trap '' INT TERM HUP
  set +e
  if [ "$code" != 0 ]; then
    echo; echo "--- The end of the backend's log"
    docker compose logs --no-log-prefix --tail 60 backend 2>/dev/null
  fi
  if [ -f "$CHECK_WORK/zap-report.html" ]; then
    mkdir -p "$report"
    cp "$CHECK_WORK"/zap-report.* "$report/"
  fi
  docker compose --profile attack down -v --remove-orphans >/dev/null 2>&1 || echo "Not everything was removed: docker compose -p carepath-check down -v" >&2
  rm -rf "${work:?}" "${server:?}/backups"
  rm -f "$server/.env"
  echo; echo "=== Release check ==="
  for done in "${passed[@]}"; do echo "passed  $done"; done
  if [ "$code" = 0 ]; then echo "All parts passed."; else echo "FAILED  $part"; fi
  exit "$code"
}
trap finish EXIT
trap 'exit 130' INT TERM HUP

begin() { part="$1"; echo; echo "=== $part"; }
end() { passed+=("$part"); }
journey() { python3 -B "$here/journey.py" "$@"; }

{ echo "$marker"; cat "$server/.env.example"; } > "$server/.env"
sed -i -e "s|^APP_BASE_URL=.*|APP_BASE_URL=https://localhost|" -e "s|^COMPOSE_PROFILES=.*|COMPOSE_PROFILES=|" \
       -e "s|^PLATFORM_ADMIN_EMAIL=.*|PLATFORM_ADMIN_EMAIL=operator@example.test|" "$server/.env"
"$server/gen-secrets.sh" >/dev/null
setting() { sed -n "s/^$1=//p" "$server/.env"; }
base=http://127.0.0.1:18080
walk() { setting PLATFORM_ADMIN_PASSWORD | journey run --contract "$contract" --operator-email operator@example.test "$@"; }

begin "The setup starts"
docker compose up -d --wait "$build"
end

begin "The journey through the product"
walk --base "$base" --out "$work/state.json"
end

begin "Backup, the disk deleted, restore, the same data"
"$server/backup.sh"
backup="$(ls "$server"/backups/*.dump.gpg)"
docker compose down -v
docker compose up -d --wait db
"$server/restore.sh" "$backup" --yes
journey verify --base "$base" --state "$work/state.json"
end

if [ "$attack" = yes ]; then
  begin "The attack"
  zap=http://127.0.0.1:18090
  ask_zap() { curl -sS --fail --noproxy '' -x "$zap" "http://zap/JSON/$1"; }
  docker compose --profile attack up -d zap
  for _ in $(seq 60); do ask_zap core/view/version/ >/dev/null 2>&1 && break; sleep 3; done
  # A clinic of its own, seen by ZAP: every request goes through it.
  walk --base http://web:8080 --proxy "$zap" --out "$work/attacked.json"
  cp "$here/zap.yaml" "$CHECK_WORK/"
  echo "Not attacked (zap.yaml says why):"
  sed -n 's|^ *- "http://web:8080\(/api/.*\)"|  \1|p' "$here/zap.yaml"
  ask_zap "automation/action/runPlan/?filePath=/zap/wrk/zap.yaml" >/dev/null
  for _ in $(seq 180); do # 30 minutes at most: the plan's own limit is 20 for the attack
    sleep 10
    plan="$(ask_zap "automation/view/planProgress/?planId=0")"
    [ -z "$(python3 -c 'import json,sys; print(json.load(sys.stdin)["finished"])' <<<"$plan")" ] || break
  done
  ask_zap "stats/view/siteStats/?site=http://web:8080&keyPrefix=stats.code" > "$work/codes.json"
  ask_zap "ascan/view/scanProgress/?scanId=0" > "$work/rules.json"
  # The tokens still work, so the attack reached what is behind the sign-in.
  journey alive --base "$base" --state "$work/attacked.json"
  python3 -B "$here/findings.py" --plan <(echo "$plan") --codes "$work/codes.json" --rules "$work/rules.json" \
    --report "$CHECK_WORK/zap-report.json" --accepted "$here/zap-accepted.json"
  end
fi
