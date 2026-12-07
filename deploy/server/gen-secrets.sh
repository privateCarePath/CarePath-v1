#!/usr/bin/env bash
# Fills every empty secret in .env with a fresh random value. Values already set are
# kept, so it is safe to run again. Needs openssl.
set -euo pipefail
cd "$(dirname "$0")"
[ -f .env ] || { echo "No .env here. Run: cp .env.example .env" >&2; exit 1; }

secrets=(DB_OWNER_PASSWORD DB_PASSWORD REDIS_PASSWORD PLATFORM_ADMIN_PASSWORD
         MANAGEMENT_PASSWORD JWT_SECRET NATIONAL_ID_PEPPER NATIONAL_ID_ENCRYPTION_KEY
         RATE_LIMIT_KEY_SECRET BACKUP_PASSPHRASE)
filled=()
for name in "${secrets[@]}"; do
  if grep -qE "^${name}=$" .env; then
    value="$(openssl rand -hex 32)"   # 64 hex characters: no quoting problems anywhere
    sed -i.bak "s|^${name}=$|${name}=${value}|" .env
    filled+=("$name")
  elif ! grep -qE "^${name}=" .env; then
    echo "${name}=$(openssl rand -hex 32)" >> .env
    filled+=("$name")
  fi
done
rm -f .env.bak
chmod 600 .env
if [ ${#filled[@]} -eq 0 ]; then
  echo "Every secret was already set; nothing changed."
else
  echo "Generated: ${filled[*]}"
  echo "Now copy .env to a password manager. The platform admin password is PLATFORM_ADMIN_PASSWORD."
fi
