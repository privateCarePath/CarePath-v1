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
| `restore.sh` | Puts a backup in the place of the live database |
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
   nano .env            # APP_BASE_URL, PLATFORM_ADMIN_EMAIL, TUNNEL_TOKEN (+ Turnstile, + email)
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

## Email (optional): "Forgot your password?"

Without email, a colleague who forgets their password asks a clinic administrator for a link. With it,
staff help themselves: they confirm their email once with a code, and can then get a new-password link by
email. The pages appear by themselves once the two settings below are in place.

1. **Account.** Sign up at [resend.com](https://resend.com). The free plan allowed 100 emails a day and
   3,000 a month when this was written; check their pricing page. Past the limit nothing is sent, and a
   person who asks for a code is told so.
2. **Prove the domain is yours.** In Resend: Domains, Add domain. Use a subdomain such as
   `mail.example.com`, so that these emails can't harm the standing of your main address. Resend shows a few
   DNS records (DKIM, SPF, MX). In Cloudflare: your domain, DNS, Records; copy each one exactly, as
   "DNS only" where Cloudflare asks. Verifying usually takes minutes, and can take up to 72 hours.
3. **Leave click and open tracking off** in that domain's settings. Tracking rewrites links, so the
   one-time password link would pass through another address.
4. **Key.** API Keys, Create API key: permission "Sending access", limited to that domain. It is shown once.
   Put it straight into `.env` on the server, and in the password manager. Never in a chat, an email or Git.
   ```
   RESEND_API_KEY=<the key>
   MAIL_FROM="CarePath <no-reply@mail.example.com>"
   ```
   Keep the quotes: without them `backup.sh` can't read `.env`, and the nightly backup stops.
   Set both or neither: a key without a sender stops the backend from starting.
5. **Start it:**
   ```bash
   docker compose up -d backend
   ```
6. **Try it with your own login.** Sign in to a clinic: a strip asks you to confirm your email. Send yourself
   the code, type it, sign out, then use "Forgot your password?". If nothing arrives, look in spam, then in
   `docker compose logs backend`: a failed email is logged with the login's number and a reason, never with
   the address, the code or the link. Resend's own Emails page shows what it did with each one.

Resend sees staff email addresses and clinic names (never patient data). Include it in your legal review of
Law 151/2020. To switch email off, empty both settings and start the backend again.

**Ask every administrator to confirm their email.** One who forgets the password before confirming, in a clinic with no
other administrator, still can't get back in.

## Sharing a record by QR: off until a lawyer has answered

With their own phone, a patient can let one doctor read their visits and allergies from other clinics for 24 hours
(D32). `RECORD_SHARING` in `.env` decides whether it is there:

- `off` (the default): no button, no page, and its addresses answer like any address that doesn't exist. While it is
  off, nobody can read a share that was made before.
- `trial`: it works, and both screens say that it is for made-up data only. **Never on a server with real patients.**
- `on`: the backend refuses to start while the consent text is a draft. It waits for the lawyer's answers in
  [the design](../../docs/superpowers/specs/2026-12-30-record-sharing-design.md) (L1 to L9).

Change the value, then `docker compose up -d backend`. To show it with made-up people, on a laptop and a phone, see
[`deploy/demo`](../demo/README.md).

## Checking doctors

A doctor can record visits only after you have checked their syndicate licence. They send their number on My
account; you decide on the console's Doctors page (`/platform/doctors`). You aren't told about a new request:
the number beside "Doctors" at the top of the console shows how many wait, so look there every working day.

1. Open the doctor. Check that the clinic, the name and the specialty are who you expect.
2. **First tick: the syndicate lists this name, and the specialty fits.** For a doctor, "Open the syndicate's
   search" opens the Medical Syndicate's page; look for the name under the specialty. For a dentist or a
   physiotherapist there is no search to open, so ask their syndicate.
3. **Second tick: you saw the syndicate card, and the name and number match.** Call the clinic on the number
   shown (not on one the doctor gives you), and ask to see the card on a video call or in a photo.
   **Delete the photo afterwards,** from the chat, the phone and its backup. CarePath stores only your tick.
4. Verify, or reject with a reason. The doctor reads the reason, so write what they should do, for example
   "The number doesn't match your card. Please send it again."

- **"The same number was sent by…"** means that another login uses the same licence. That is fine for one
  doctor who works at two clinics: each is checked by itself. If the names differ, verify neither until you know
  whose card it is.
- **The specialty was typed wrong:** don't verify. Ask the clinic's administrator to remove the doctor and
  invite them again with the right one. Once they join, the number is back under Waiting by itself.
- **The name was typed wrong:** CarePath can't change it yet. If it is a small difference in spelling and the
  card is clearly theirs, that is your call. If it is another name, reject; the clinic has to invite the doctor
  again with another email.
- **A verified doctor is waiting again with the same number:** the clinic removed them and invited them again
  with another specialty. Check that the new one fits, as the first time.
- **Withdraw verification** when a card turns out to be false, or the syndicate has struck the doctor off. It
  works from the doctor's next action. Visits they recorded stay as they are.
- Every decision is kept with who made it and when. It can't be changed or deleted.

### Releasing the licence check

From the moment this version starts, **no doctor can record a visit until you have verified them,** also those
who recorded visits yesterday. They can still sign in and read files. To keep the gap short:

1. A few days before, tell each clinic the day and what each doctor needs: their registration number, and the
   syndicate card.
2. Collect and check the photos of the cards in those days. Keep them until the number is verified, then
   delete them.
3. Release outside clinic hours.
4. Ask every doctor to sign in, open My account and send their number. Verify each one as it arrives.
5. Before the first clinic opens, look at the Doctors page: "Waiting" should be empty, and every doctor you
   expect should be under "Verified". One who is in neither hasn't sent a number yet.

There is no switch to turn the check off.

## Before each release

1. On GitHub: Actions, "Release check", Run workflow. Wait for green
   ([what it does](../check/README.md)). If it is red, don't release.
2. Tell the clinics what changes for them, a few days before if they have to do something.
3. Outside clinic hours: `./backup.sh`, and copy the file off the server.
4. `git pull && docker compose build --pull && docker compose up -d`
5. Open the sign-in page, sign in, and look at `docker compose logs --since 10m backend` for errors.

### Going back to the version before

When the new version is broken and can't wait for a fix. Look first at "Database migration?" in the release's pull
requests: did it only **add** things to the database, or did it change or remove something?

- **It only added things, or has no migration.** The version before runs on the new database, and nothing recorded
  is lost:
  ```bash
  git checkout <the commit before> && docker compose build && docker compose up -d
  ```
- **It changed or removed something, or the version before doesn't work on the new database.** Build the version
  before, and restore the backup of step 3 with it. What was recorded in between is lost. The second command takes
  `restore.sh` from the new version, because an old one may not have it:
  ```bash
  git checkout <the commit before> && docker compose build
  git checkout main -- restore.sh && ./restore.sh backups/carepath-<time>.dump.gpg
  ```

The server then stays on that commit. Before the next update: `git checkout main`.

## Everyday tasks

| Task | Command (in `deploy/server`) |
|---|---|
| Update to the latest code | `git pull && docker compose build --pull && docker compose up -d` |
| Logs | `docker compose logs -f backend` (or `web`, `db`) |
| Restart one service | `docker compose restart backend` |
| Check a backup restores | `./restore-test.sh` (monthly) |
| Restore a backup for real | `./restore.sh <file>`: see below first |
| System updates in a month without a new version | `docker compose build --pull --no-cache && docker compose up -d` |
| Free disk from old images and builds | `docker image prune -f && docker builder prune -f` |

If the build check on GitHub ("No known serious hole in the images") turns red without a change of yours, a new
hole was published. Update the library it names, or read about the hole and add it to `.trivyignore.yaml` with
the reason it can't reach CarePath and an end date.

Database migrations run by themselves when the backend starts (Flyway, as the
owner role). The app itself connects as `carepath_app`.

## Restoring for real (disaster recovery)

Only when the live database is lost or damaged: everything recorded after the backup was made is lost.

```bash
./restore.sh backups/carepath-<time>.dump.gpg
```

It shows the file and asks you to type `restore`. The backup is unpacked next to the live database first, so a
wrong passphrase, a damaged file or a full disk changes nothing, and the app keeps running. Then the app stops for
about a minute while the two change places. If the app can't start on the backup, they change back. The old
database is deleted only once the app runs. Everyone signs in again if their session is newer than the backup.
If you stop it, or it fails, it puts everything back by itself; `restore.log` says what happened.

**After a restore, access that was taken away since the backup is back:** staff who were removed, licences and
portal access that were withdrawn, clinics that were suspended, and old passwords. Withdraw those licences and
suspend those clinics again yourself, and ask each clinic the same day whom they removed since the backup's time.

It needs free disk for a second copy of the database, plus 1 GB.

- **A new server.** Do steps 1 and 3 of "First install", but copy `.env` back from the password manager instead of
  running `gen-secrets.sh`: without the same `BACKUP_PASSPHRASE` the backup can't be opened, and without the same
  `NATIONAL_ID_PEPPER` no ID card matches again. Copy the backup file to `backups/`, then run `./restore.sh`. It
  starts everything.
- **The database doesn't start at all** (`docker compose logs db`). Copy its files somewhere safe, give Postgres
  an empty volume, and restore into it:
  ```bash
  docker compose down
  docker run --rm -v carepath_pgdata:/from -v "$PWD":/to postgres:16 tar czf /to/damaged-pgdata.tgz -C /from .
  docker volume rm carepath_pgdata
  ./restore.sh backups/carepath-<time>.dump.gpg
  ```
  `damaged-pgdata.tgz` holds patient data and isn't encrypted: delete it when you no longer need it.
- **"An earlier restore was cut off."** The server went off in the middle. `carepath` is then the backup, and
  `carepath_before_restore` is the database from before. Nothing is deleted until you choose. Start the app
  (`docker compose up -d`), sign in and look which one you want.

  **Back to the database from before:**
  ```bash
  docker compose stop backend web redis
  docker compose exec db psql -U carepath_owner -d postgres -c "ALTER DATABASE carepath RENAME TO carepath_restore" -c "ALTER DATABASE carepath_before_restore RENAME TO carepath"
  docker compose up -d
  ```
  `carepath_restore` is then the backup. The next restore deletes it, or you do.

  **Keep the backup:** this deletes the database from before, for good.
  ```bash
  docker compose exec db psql -U carepath_owner -d postgres -c "DROP DATABASE carepath_before_restore"
  ```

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

See `docs/LATER.md`. In short: no SMS provider, a single server (no
failover), and no metrics dashboard. All of these can be added without changing
the application code.
