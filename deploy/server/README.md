# CarePath on one server (the cheap first-version setup)

The whole system on one small Linux server with Docker, behind Cloudflare's free
plan. Expected cost: a VPS with 2 vCPU / 2–4 GB RAM (roughly €5–10 a month) plus a
domain. Everything else here is free.

```
visitor ── Cloudflare (WAF, Turnstile, TLS) ── tunnel ──▶ cloudflared
                                                            │ edge network
                                                            ▼
                                                  web: nginx (SPA + /api/ proxy)
                                                            │ app network (internal)
                                                            ▼
                                                  backend: Spring Boot
                                                            │ data network (internal)
                                                   ┌────────┴────────┐
                                                   ▼                 ▼
                                               Postgres 16         Redis 7
```

No container publishes a port. cloudflared dials out to Cloudflare, so the server
needs no open inbound port at all (only SSH, which you can also put behind Cloudflare).

| File | What it is |
|---|---|
| `docker-compose.yml` | The five services above |
| `backend.Dockerfile`, `web.Dockerfile` | Images, built from the repository root |
| `nginx.conf.template` | Serves the SPA with the shell CSP and security headers; proxies `/api/` |
| `db-init/01-app-role.sh` | Creates `carepath_app`, the limited role the app runs as (no DELETE, no DDL) |
| `.env.example` | Every setting; copy to `.env` |
| `gen-secrets.sh` | Fills every empty secret in `.env` with a random value |
| `backup.sh`, `restore-test.sh` | Encrypted nightly backup, and a restore check that never touches the live database |
| `docker-compose.local.yml` | Try it on your own machine at http://localhost:8080 |

## First install

1. **Server.** Any Ubuntu/Debian VPS. Install Docker (with the compose plugin) and gpg.
   Check where the server may be before you buy: Egypt's Law 151/2020 restricts
   moving personal health data abroad.
2. **Cloudflare.** Follow `deploy/cloudflare/README.md`. In `terraform.tfvars` keep
   `api_subdomain = "app"` and `origin_service = "http://web:8080"`: the app and its
   API share one hostname. Note the `tunnel_token` (and the Turnstile keys if you want
   the bot check).
3. **Code and settings.**
   ```bash
   git clone <this repository> /opt/carepath && cd /opt/carepath/deploy/server
   cp .env.example .env
   nano .env            # APP_BASE_URL, PLATFORM_ADMIN_EMAIL, TUNNEL_TOKEN (+ Turnstile)
   ./gen-secrets.sh     # every other secret
   ```
   Then **copy the finished `.env` into a password manager.** Without
   `NATIONAL_ID_PEPPER`, no ID card can be matched again to a patient already
   verified (CarePath keeps only a fingerprint of the number, never the number),
   and without `BACKUP_PASSPHRASE` no backup can be opened.
4. **Start.**
   ```bash
   docker compose up -d --build
   docker compose ps          # all "running"; backend "healthy" after ~30 s
   ```
   Open `APP_BASE_URL`. The platform admin is `PLATFORM_ADMIN_EMAIL` with the password
   `PLATFORM_ADMIN_PASSWORD` from `.env`.
5. **Backups.** Run `./backup.sh` once, then `./restore-test.sh` and check it prints
   the row counts. Then add the nightly job (`crontab -e`):
   ```
   15 2 * * *  /opt/carepath/deploy/server/backup.sh >> /var/log/carepath-backup.log 2>&1
   ```
   For a copy off the server (recommended), install rclone, configure a remote
   (Cloudflare R2 has 10 GB free) and set `BACKUP_RCLONE_REMOTE`.
6. **Uptime alert (free).** Point UptimeRobot or similar at
   `https://<your host>/api/v1/health`; it returns `{"status":"UP"}`.

## Everyday tasks

| Task | Command (in `deploy/server`) |
|---|---|
| Update to the latest code | `git pull && docker compose up -d --build` |
| Logs | `docker compose logs -f backend` (or `web`, `db`) |
| Restart one service | `docker compose restart backend` |
| Check a backup restores | `./restore-test.sh` (monthly) |
| Free disk from old images | `docker image prune -f` |

Database migrations run by themselves when the backend starts (Flyway, as the
owner role). The app itself connects as `carepath_app`.

## Restoring for real (disaster recovery)

Only when the live database is lost or damaged. Stop the app, restore the newest
backup into a fresh database, start again:

```bash
docker compose stop backend web
docker compose exec -T db psql -U carepath_owner -d postgres \
  -c "DROP DATABASE carepath WITH (FORCE);" -c "CREATE DATABASE carepath;"
docker compose exec -T db psql -U carepath_owner -d postgres \
  -c "REVOKE ALL ON DATABASE carepath FROM PUBLIC;" -c "GRANT CONNECT ON DATABASE carepath TO carepath_app;"
set -a; . ./.env; set +a
gpg --batch --pinentry-mode loopback --decrypt --passphrase-fd 3 backups/<file>.dump.gpg \
    3< <(printf '%s' "$BACKUP_PASSPHRASE") \
  | docker compose exec -T db pg_restore -U carepath_owner -d carepath --exit-on-error
docker compose up -d
```

On a brand-new server, copy `.env` back from the password manager first; the
backup is useless without the same `NATIONAL_ID_*` keys.

## Try it locally

```bash
cp .env.example .env
# set APP_BASE_URL=https://localhost and COMPOSE_PROFILES= (empty), then:
./gen-secrets.sh
docker compose -f docker-compose.yml -f docker-compose.local.yml up -d --build
```

Open http://localhost:8080. `docker compose down` stops it; add `-v` to also delete
the database.

## Why each piece is set the way it is

- **One origin.** The frontend calls `/api/v1` on its own host, so nginx proxies
  `/api/` to the backend. No CORS, and the refresh cookie stays `SameSite=Strict`.
- **The CSP comes from the frontend's code.** `web.Dockerfile` asks `vite.config.ts`
  for the shell policy (`frontend/src/shellCsp.ts`), the same one `npm run preview`
  and the backend's tests use. The Turnstile origin is added only when
  `VITE_TURNSTILE_SITE_KEY` is set, so set it together with `TURNSTILE_ENABLED=true`
  and `TURNSTILE_SECRET_KEY`.
- **Real visitor IPs for rate limits.** Only cloudflared can reach nginx, and
  Cloudflare overwrites `CF-Connecting-IP` on every request. nginx forwards that value
  as `X-Forwarded-For`, replacing anything the visitor sent, and Tomcat trusts it from
  nginx's private address. Login rate limits therefore count per visitor, and a
  visitor can't pick their own bucket.
- **`/actuator` never leaves the server.** nginx answers 404, and Cloudflare blocks it too.
- **Least privilege in the database.** Flyway migrates as `carepath_owner`; the app
  runs as `carepath_app`, which the migrations grant SELECT/INSERT/UPDATE only.
- **Patients' details stay out of the logs and nginx's disk.** A database error names the constraint, not the
  row's values, in the backend's log and in Postgres's own. nginx logs an address without what follows the
  `?`, where a search has the name and the mobile, and keeps requests and answers in memory. One exception:
  Postgres logs a failed statement as it was typed, so SQL you type by hand is logged with its values.
- **Redis keeps nothing on disk.** It holds rate-limit buckets and a session cache,
  both safe to lose on restart.
- **Small memory limits** (backend 768 MB, nginx 192 MB) so a leak can't take the
  whole server down.

## Not in this setup yet

See `docs/LATER.md`. In short: no email or SMS provider, a single server (no
failover), and no metrics dashboard. All of these can be added without changing
the application code.
