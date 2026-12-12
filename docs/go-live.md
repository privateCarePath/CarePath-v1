# Running CarePath Hospital at a hospital

One server inside the hospital runs everything (web server, app, database, backups). Staff use it over the
hospital's own network, so it keeps working when the internet is down. The legal and management checklist
(data protection licence, DPO, patient consent, outside penetration test) is kept in the go-live checklist
document shared with each hospital.

## 1. Server

- 4 CPU cores, 16 GB RAM, 2 x 500 GB SSD in RAID 1, a UPS, Linux with Docker Engine and the compose plugin.
  The load tests (README) ran on a 2-CPU, 7 GB machine shared with the test itself: still fast at 800 staff online.
- A fixed internal IP address and, if the hospital has internal DNS, a name such as `carepath.hospital.local`.
- A backup box (NAS) mounted on the server, for example at `/mnt/nas/carepath`.
- Remote support only through an outgoing VPN (WireGuard or Tailscale). Open no ports to the internet.

## 2. Install

```bash
git clone <repo> carepath && cd carepath
cp .env.example .env
# .env: CP_DB_PASSWORD and CP_JWT_SECRET = openssl rand -base64 48; CP_PROFILE=prod;
#       CP_ALLOWED_ORIGINS=https://carepath.hospital.local (the address staff type)
```

## 3. HTTPS

```bash
sudo deploy/make-certs.sh carepath.hospital.local 192.168.1.10   # every name and IP staff may type
```

- Install `certs/ca.crt` on every workstation as a trusted root (Windows: certlm.msc > Trusted Root
  Certification Authorities, or a group policy).
- Move `certs/ca.key` to a USB stick in the hospital safe and delete it from the server.
- Renew within 825 days: bring the key back, run the same command, remove the key again.
- Only TLS 1.2 and 1.3 are served on port 443; port 80 only redirects. The session cookie is Secure.

## 4. Backups

On a laptop, never on the server:

```bash
age-keygen -pq -o carepath-backup.key      # age 1.3 or later
```

- Put the public key (the `age1pq...` line) in `.env` as `CP_BACKUP_RECIPIENT`.
- Keep two copies of `carepath-backup.key`: the hospital safe and WM Solutions. Without it no backup can be read.
- `.env`: `CP_BACKUP_HOST_DIR=/mnt/nas/carepath` and `sudo chown 70 /mnt/nas/carepath` (the backup container's user).
- Optional second copy: mount another place inside Egypt into the backup container and set `CP_BACKUP_COPY_DIR`.
  Storing health data outside Egypt needs a PDPC transfer licence.

Every night at `CP_BACKUP_TIME` (default 02:30 Cairo) the backup container dumps the database, encrypts it and keeps
14 daily, 8 weekly and 12 monthly copies, each with a `.sha256` checksum. It also backs up once when it starts if
the last good backup is over a day old. `docker compose ps` shows the backup service as unhealthy when the last good
backup is more than 26 hours old.

## 5. Start

```bash
docker compose up -d --build
docker compose ps          # all services up; backup healthy after its first run
```

Create the hospital and its first admin, once:

```bash
docker compose run --rm -e CAREPATH_BOOTSTRAP_HOSPITAL="مستشفى النور" -e CAREPATH_BOOTSTRAP_ADMIN=admin backend
```

It prints a single-use link (valid 24 hours, `CP_SETUP_LINK_TTL`). Open it on a hospital computer and set the admin
password. The admin then adds staff in **Settings > Users**: each new user gets their own single-use link to set a
password, and a forgotten password gets a new link from the same screen. Running the command again with the same
admin username changes nothing.

## 6. Monthly restore drill

```bash
docker compose cp /path/from/safe/carepath-backup.key backup:/tmp/k
docker compose exec backup restore.sh /backups/daily/<latest>.dump.age /tmp/k
docker compose exec backup rm /tmp/k
```

The backup restores into the scratch database `restore_check` and prints its schema version and row counts.
Compare them with the live system and write the date and counts in the drill log.

## 7. Disaster recovery (new server)

1. Install as in sections 2-3 with the same `.env` values and certificates.
2. Start only the database and backup services: `docker compose up -d db backup`.
3. Copy the latest backup and the key into the backup container, then restore into the empty live database:
   `restore.sh <file> <key> carepath_hospital`. It refuses if that database already has tables.
4. `docker compose up -d` and log in.

The Deploy check workflow runs steps 6 and 7 on every push to the `hospital` branch: it empties the live database,
restores it and checks the app runs on it.

## 8. Updates

```bash
git pull && docker compose up -d --build
```

Database changes apply by themselves at start (Flyway). Take a backup first: `docker compose exec backup backup.sh once`.
