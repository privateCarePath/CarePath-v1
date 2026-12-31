# Saved for later

The first version runs on one cheap server (`deploy/server`). These items are left
out on purpose, to keep cost and work down. Each one says what it would add, what
it costs, and the sign that it's time.

## Infrastructure

| Item | What it adds | Rough cost | Time to add it when… |
|---|---|---|---|
| **Point-in-time recovery** (WAL archiving, e.g. pgBackRest or WAL-G to R2/B2) | Today's nightly dump can lose up to a day of records. WAL archiving cuts that to minutes. | Free software, plus storage | The first clinic records real visits every day. **Do this one first.** |
| **Second server / failover** | Survives one server dying. Today a dead server means downtime until it's restored from backup. | ×2 the server cost, plus managed Postgres if used (~€15–50/month) | Clinics depend on it during opening hours |
| **Managed Postgres** | Backups, upgrades and failover handled by the provider | ~€15–50/month | Nobody has time to run the database |
| **Deploy automation** (CI builds images, pushes to a registry, server pulls) | No building on the server; one-click rollback | Free (GitHub Actions + GHCR) | Updates become frequent, or the server is too small to build |
| **Metrics and dashboards** (Prometheus + Grafana, or Grafana Cloud free tier) | Graphs for latency, errors, DB pool, rate-limit store errors (A11 alert on "Rate-limit store rejected credentials") | Free tier, or a few €/month | More than a handful of clinics |
| **Central logs** | Search logs from outside the server | Free tier | Debugging over SSH gets painful |
| **Cloudflare Pro** | Full Managed WAF ruleset (`plan = "pro"` in `deploy/cloudflare`) | ~$20+/month | Real traffic, or a security review asks for it |
| **Cloudflare BAA / data-processing agreement** | Legal cover for patient data passing through Cloudflare | Enterprise plan | Before real patient data, if your legal review requires it |
| **Load test** | How many people one small server carries, and what gives way first | Free | Before the third or fourth clinic |

## Outside services

| Item | Unblocks | Rough cost | Time to add it when… |
|---|---|---|---|
| **Invites by email** (the sending is built: D26, Resend) | Invites and an administrator's password links sent instead of handed over | Free tier | Admins tire of passing links by hand |
| **SMS provider** (needs an approved Sender ID) | Login OTP (B2), recovery codes, signup verification | Per message | Patients sign up on their own instead of at reception |
| **File storage + virus scan** | Attachments (B5), doctor syndicate card upload (B4) | Storage is cheap; scanning is the work | Clinics ask to upload lab results or scans |
| **Photo identity check** (method B): a provider with a data-processing agreement Egyptian law allows | Patients verify their national ID card by photo and selfie instead of at the desk; switch `carepath.identity.photo.enabled` ([spec 2026-12-08](superpowers/specs/2026-12-08-national-id-verification-design.md)) | Per check | Patients ask to verify without visiting a clinic |
| **Portal access for passport patients**: a card check that isn't a national ID | Patients registered by passport sign in to the portal | Free (work only) | A clinic with foreign patients asks for it |

## Product (after the core loop works)

The first version is: a clinic is onboarded, a doctor records a visit, the patient
sees it and can confirm or dispute it. These wait until that loop is live:

- Patient self-signup and platform consent (B3)
- Single-identifier login and OTP (B1, B2)
- Doctor signup and facility applications (B4)
- Attachments (B5)
- Settings: sessions, 2FA, notifications (B7)
- What appointments (B8, D30) left out: patients booking online or seeing their appointments in the portal,
  reminders by SMS or WhatsApp, doctors' working hours and slots, payments, and a Book button on the patient's file
- What the day's queue (B8a, D31) left out: a waiting-room screen, sending a patient from one department or doctor to
  another in one step, and one count of numbers for the whole clinic.
- What sharing by QR (B6, D32) left out: emergencies without consent, sharing with a whole clinic, attachments, minors,
  and telling the patient at once that a record was opened, which needs an SMS provider.
- **Correcting a booking's typed name, mobile or note.** Today: cancel it and book again, with a new number.
- **Taking out the name and mobile of someone who booked by phone and never came.** They stay with the appointment,
  since nothing is deleted. Decide how long with the rest of what Law 151/2020 asks.
- **A clinic's only administrator who forgot the password before confirming their email.** With a confirmed
  email they get a link themselves (D26). Without one, nobody at the clinic can make them a link, and the
  operator can't either: the console sends a new link only while the first admin hasn't accepted. Until then:
  ask every administrator to confirm their email, and every clinic to have two administrators.
- **An email that says "your password was changed".** Today the person sees it on My account.
- **Changing a staff member's name, email or specialty.** A login keeps its person, so a wrong name or an old
  email stays as it was typed in the invite. A doctor's wrong specialty can be put right only by removing them
  and inviting them again, and their licence is then checked again (LIC-5). The operator compares the name and
  the specialty with the syndicate's list (D27), so a mistake there costs a call to the clinic.
- **Long-term illnesses** (diabetes, blood pressure, pregnancy) beside the allergies. Allergies came first, alone
  (D29): a list of illnesses needs its own rules for what ends one and who may say so.
- **Asking about allergies again after some time.** "No known allergies" shows the day it was asked, however long
  ago; nothing reminds anybody to ask again.
- **Allergies in the patient's PDF and on the printed visit.** Both hold visits only. A paper copy goes stale
  without saying so, so it needs its date beside it.
- **An email to the operator when a doctor sends a licence number.** Today they see the count when they open the
  console.
