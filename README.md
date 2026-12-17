# CarePath

A shared medical record for clinics and their patients. Doctors record visits at
their facility; patients see their own history and can confirm or dispute it.

| Part | Stack | Where |
|---|---|---|
| Backend | Java 21, Spring Boot 3.5, PostgreSQL 16 (Flyway), Redis | `src/`, `pom.xml` |
| Frontend | React 18, TypeScript, Vite | `frontend/` |
| Edge | Cloudflare free plan (WAF, Tunnel, Turnstile) as Terraform | `deploy/cloudflare/` |
| Server | Docker Compose on one small VPS | `deploy/server/` |

## Run it for development

```bash
docker compose -f docker-compose.dev.yml up -d     # Postgres + Redis
mvn spring-boot:run                                 # backend on :8080 (dev profile)
cd frontend && npm install && npm run dev           # frontend on :5173, mock API
cd frontend && VITE_API_MODE=live npm run dev       # frontend against the backend
```

Tests: `mvn verify` (integration tests need Docker) and, in `frontend/`,
`npm test && npm run typecheck`.

## Run it on a server

See [`deploy/server/README.md`](deploy/server/README.md): one VPS, five containers,
no open ports, encrypted nightly backups, roughly €5–10 a month.

## Status

Built: facilities and staff (A1), staff and platform login (A2), the clinic ID
check, and the screens a live build serves:
- `/invite`: set a password from an invite link.
- `/staff/login`: choose the clinic, then email and password.
- `/staff`: for a clinic admin, the staff list (active people and open invites,
  invite by link, WhatsApp or QR code, resend, cancel, remove with a reason).
  Other staff see a signed-in placeholder until their screens exist.
- `/platform`: the platform console (add a clinic and its first admin, check the
  licence, verify, reject, suspend, resend the first admin's invite). In
  production it sits behind Cloudflare Access; see
  [`deploy/cloudflare/README.md`](deploy/cloudflare/README.md).

The Track B screens (one-identifier login, recovery, signup) appear only in mock
mode, as the design preview, until the backend serves that contract (B1, B3).
Next: audit log, patients, visits, the patient portal. The plan and its decisions
are in [`docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md`](docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md);
what is left out of the first version on purpose is in [`docs/LATER.md`](docs/LATER.md).

Known gap: no message is sent yet. Invite links are copied and sent by hand
(WhatsApp, QR code or copy), until SMS and email sending are set up.
