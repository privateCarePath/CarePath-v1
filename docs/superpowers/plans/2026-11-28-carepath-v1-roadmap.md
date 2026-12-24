# CarePath v1 — Build Roadmap

**Date:** 2026-11-28
**Inputs:**
- `docs/port/PORT-CHECKLIST.md`: the inventory of the legacy closed-Beta scope (65 endpoints, 150 rules, 853 test methods).
- Design canvas "CarePath SaaS frontend design" (claude.ai artifact `LVuRZiNknFp99Qb2W6XAyC`). It has these pages: `CarePath`, `CarePath Basic`, `CarePath Auth`, `CarePath Visits`, `Patient Record`. Its handoff docs are `HANDOFF-BASIC.md`, `VISITS-HANDOFF.md`, `AUTH-CONTRACT.md`, `AUTH-INVENTORY.md` and `AUDIT.md`.

## Decisions taken (2026-11-28)

| # | Decision | Effect |
|---|---|---|
| D1 | **Port the legacy scope first, then build the design.** | Track A ports the legacy areas onto this repo along with their tests. Track B adds the design's new contract on top. |
| D2 | **Stack:** Java 21, Spring Boot 3.5.x (upgraded from legacy 3.4.5), jjwt 0.12.x, Maven, Postgres 16, Flyway, Testcontainers. Package **`com.carepath`**, the same as legacy. Frontend: React + TypeScript + Vite. | Legacy code and tests port class-for-class with no renames. |
| D3 | **Minors are blocked in Beta.** Registering a patient under 21 or `INTERDICTED` returns `422 MINOR_NOT_SUPPORTED_IN_BETA`. A visit for a non-full-capacity patient is refused the same way. | Closes STOP (ج) rows 1–3 and Unknown #4. Guardianship, the companion and `visit.companion_*` are not ported. |
| D4 | **Redis, multi-instance from day one.** | The rate limiter runs on Redis, which fixes the ADR-002 in-memory gap. The session revalidation and lookup caches are ported and stay fail-open. ShedLock uses JDBC. |
| D5 | **Tenant filter fails closed** (default — confirm). `TenantFilterAspect` throws `TenantIsolationException` when no tenant is bound, instead of proceeding unscoped. Everything else keeps the legacy names and behaviour. Nested binding goes through the new `TenantScope` (save/restore). The portal and platform read through repositories that aren't `TenantScopedRepository`. | Closes TEN-R7 and the ADR-002 `clear()` gap. |
| D7 | **Error shape** (default — confirm). Track A keeps the legacy `ErrorResponse` `{timestamp,status,error,message,code,fieldErrors}` with the legacy codes, plus two rules: `code` is always set, and `message` is a fixed server string that never contains input. The code-only shape moves to B1. | Frontend port (A9) needs no error-parsing change. |
| D8 | **Rate-limit key secret** (default — confirm). A new required secret, `RATE_LIMIT_KEY_SECRET` (min 32), keys HMAC-SHA256 account buckets for **all three realms** (staff, patient, platform). Login buckets fail closed (`503 RATE_LIMIT_UNAVAILABLE`) and the rest fail open. | Closes Unknown #7 and AUTH-R1's key half. |
| D6 | **Every phase adds its own Flyway migration** (`V1` foundation, `V2` staff, …). There is no single 48-table V1. Each migration writes its `carepath_app` grants. | Closes the §3.4 grants gap one phase at a time. |
| D9 | **`person` moves from A4 to A1** (2026-11-29). `staff_role.person_id` needs it. The national-ID hash becomes HMAC-SHA256 keyed with `NATIONAL_ID_PEPPER` (min 32), replacing SHA-256(pepper ‖ id). | Closes Unknown #15. A4 keeps the parser, patient, search and lookup. |
| D10 | **One-call clinic onboarding** (2026-11-29). `POST /api/v1/platform/facilities` creates the facility (PENDING), the first admin's person and inactive user, and a PENDING ADMIN grant in one transaction. A2 sends the invite automatically. | Closes Unknown #5. |
| D11 | **No approve/reject queue in Beta** (2026-11-29). Every PENDING grant comes from an invite, and accepting it activates the grant. Revoke stays. | Closes Unknown #13. STF-R4 isn't ported. |
| D12 | **Out-of-scope legacy columns are dropped** (2026-11-29): `app_user.role`, `app_user.license_number`, `staff_role.syndicate_number`, `staff_role.id_document_id`, and the `LAB_TECHNICIAN`, `RADIOLOGIST` and `BILLING_OFFICER` staff types. | Closes Unknown #14 for A1's tables. |
| D13 | **Onboarding never matches a person by email** (2026-11-30). Each onboarding creates a new `person`; the same human at two clinics stays two persons until A4 resolves identity by national ID. | A wrong split misses a cross-reference; a wrong merge would leak another person's grants. |
| D14 | **Invites last 72 hours and are delivered by hand** (2026-11-30). The inviting admin receives `{APP_BASE_URL}/invite#token=…` once, with `Cache-Control: no-store`; only the hash is stored; a new invite supersedes the old one. | Closes Unknown #8. AUTH-R14 changes. |
| D15 | **Password reset is deferred** (2026-11-30). No email provider yet; a staff member who forgets a password is re-invited. Since D25 (2026-12-24) an administrator of the clinic hands over a password link instead. | Closes Unknown #9. AUTH-R16…R18 wait for an email provider. |
| D16 | **Portal auth moves to A7** (2026-11-30). A2 ships the staff and platform realms; portal register, login and refresh ship with `patient_account`. | A2 scope. |
| D17 | **National IDs are kept only as the HMAC fingerprint** (2026-12-08). `person.national_id_enc`, `national_id_masked` and `birth_governorate` are dropped (V4); `NATIONAL_ID_ENCRYPTION_KEY` is gone. A physical card is verified in person at the clinic desk first, by photo later; each check is a row in `identity_verification` (V5). Spec: [`2026-12-08-national-id-verification-design.md`](../specs/2026-12-08-national-id-verification-design.md). | ID-R5 and ID-R18 aren't ported; masked display becomes a "verified" badge. |
| D18 | **Visits ship without the idempotency layer** (2026-12-19). The screen prevents double submit (Save is disabled while saving). Amending a voided visit is refused (`VISIT_VOIDED`). Voiding a visit keeps its corrections visible (VIS-R8); the void response lists their ids (`live_correction_ids`) so the admin can void them too (owner's choice, 2026-12-19). Spec: [`2026-12-19-visits-design.md`](../specs/2026-12-19-visits-design.md). | Closes Unknown #17. VIS-R12 (review email) and the idempotency filter aren't ported. |
| D19 | **Patients get portal access at a clinic desk after an ID card check** (2026-12-19, the owner's choice). No self-registration; a new link from a doctor replaces forgot-password, and opens only the clinic that gave it. A patient who already has an account signs in from the link to add the clinic; the clinic never links an account (both amended 2026-12-23). The desk only checks the card; a doctor of that clinic hands over the link within 24 hours (the owner's choice, 2026-12-23). Visits from a suspended clinic stay visible to the patient. Spec: [`2026-12-19-portal-design.md`](../specs/2026-12-19-portal-design.md). | Closes Unknown #12. POR-R1, R2, R3 and R7 aren't ported. |
| D20 | **Doctors and administrators answer a patient's report** (2026-12-23, the owner's choice). Doctors see it on the visit and correct or reply; administrators see every report, without the diagnosis or notes, and can reply or withdraw the visit. The patient reads the answer, also when the visit is withdrawn. A review belongs to the version the patient read; a correction can be reviewed again. Spec: [`2026-12-23-review-dispute-design.md`](../specs/2026-12-23-review-dispute-design.md). | Closes Unknown #11. REV-R2, REV-R3 and the pending list endpoint aren't ported. |
| D21 | **Patients download their whole visit history as one PDF** (2026-12-23, the owner's choice). It holds what the portal shows, in the portal's language, without the ID number. A visit the patient reported is printed with a note and the clinic's answers; hidden and withdrawn visits are left out. The server prints it with `io.github.openhtmltopdf` 1.2.4 (LGPL 2.1+) and embedded IBM Plex fonts, and keeps no copy. Limits: 5 downloads in 10 minutes per account, two files at a time per server, and a history over 1,000,000 characters or about 50,000 lines is refused, never cut. Spec: [`2026-12-24-patient-pdf-design.md`](../specs/2026-12-24-patient-pdf-design.md). | Closes Unknown #10. |
| D22 | **Patients see who opened their record** (2026-12-24, the owner's choice). A line shows the time, the clinic, the staff member's job and one of six kinds of action: never a name, and never the exact action, which would tell the patient that a visit is hidden from them. Searches are left out, and the page says so. Only the clinics linked to the account now, with the whole history there. Spec: [`2026-12-24-patient-access-log-design.md`](../specs/2026-12-24-patient-access-log-design.md). | Closes AUD-R8. |
| D23 | **Administrators read a file's log by its number** (2026-12-24, the owner's choice). A line shows the time, the staff member's name and jobs, and the exact action. No patient name, no patient search and nothing clinical, so SEC-R5 stands. The default list has the lines the patient's page has; "Everything" adds searches and the patient's own visits to the portal. Spec: [`2026-12-24-admin-access-log-design.md`](../specs/2026-12-24-admin-access-log-design.md). | Gives the administrator's log its page. `GET /api/v1/clinic/access-log` replaces `GET /api/v1/patients/{id}/access-log`. |
| D24 | **Doctors print one visit, never a hidden one** (2026-12-24, the owner's choice). The browser prints a page with the wording that stands, so nothing new reaches the server. A visit hidden from the patient, or withdrawn, can't be printed. Spec: [`2026-12-24-visit-printing-design.md`](../specs/2026-12-24-visit-printing-design.md). | Replaces the old `PrintSummary.tsx`. The access log shows that visits were read, not that one was printed. |
| D25 | **An administrator hands over a password link** (2026-12-24, the owner's choice). It works once, for 24 hours, and changes nothing until it is used; the administrator never sees the password, and the person sees on their account page who made the link. Everyone changes their own password there. A new password ends that person's other sessions at once. Someone who left is invited again under the same login, so a login keeps its person and old visits never change name. Spec: [`2026-12-24-staff-pages-design.md`](../specs/2026-12-24-staff-pages-design.md). | Replaces the re-invite of D15. AUTH-R16…R18 (a reset by email) still wait for an email provider. |

## Track A — Port (closed Beta)

Each phase is its own plan file. A phase is done when every `[ ]` row for its area in `PORT-CHECKLIST.md` is ticked: the code and its tests are ported and green in CI.

| Phase | Area (checklist §) | Depends on | Blocking decisions still open |
|---|---|---|---|
| **A0 Foundation** | Skeleton, CI, secrets, Security §3 (chains, headers, coverage, error shape), Tenant §2, `ClientAddressResolver` (AUTH-R5), Redis limiter, ShedLock | — | none. **Plan: `2026-11-28-phase-a0-foundation.md`** |
| A1 Facility + staff core | §5 (facility, department, app_user, staff_role, platform admin), `person` (D9), `FacilityVerificationFilter` + `FacilityVerificationGateIT` (13), `PLATFORM_ADMIN_PASSWORD` secret. **Plan: `2026-11-29-phase-a1-facility-staff.md`** | A0 | none (Unknowns #5, #13, #14, #15 closed by D9–D12) |
| A2 Auth | §1, staff and platform realms (D16). Wire the JWT, session-revalidation, `RateLimitFilter` and Turnstile filters, plus the conditional `TURNSTILE_SECRET_KEY`. **Plan: `2026-11-30-phase-a2-auth.md`** | A1 | none (Unknowns #8, #9 closed by D14, D15) |
| A3 Audit / access_log | §6 | A1 | Unknown #19: audit commit ordering. Write the test first. |
| A4 Identity | §4 (minus the `person` table and national-ID crypto, which moved to A1 by D9) + SEC-R11 PHI log masking | A2, A3 | Unknown #16 closed: emergency patients, **plan: `2026-12-23-emergency-patients.md`** (done 2026-12-23). Unknown #2: clinical facts (allergies). |
| A5 Visits | §7. **Plan: `2026-12-19-visits.md`** (done 2026-12-19) | A4 | none (Unknown #17 closed by D18) |
| A7 Portal | §9, before A6 (the owner's choice, 2026-12-19). PR 1 of 2: access and sign-in, **plan: `2026-12-19-portal-access.md`** (done 2026-12-23). PR 2: the doctor hands over the link, and patients read their visits, **plan: `2026-12-23-portal-visits.md`** (done 2026-12-23) | A5 | none (Unknown #12 closed by D19) |
| A6 Review / dispute | §8. PR 1 of 2: the patient's side, and the doctor's view and reply, **plan: `2026-12-23-review-dispute.md`** (done 2026-12-23). PR 2: the administrator's page, **plan: `2026-12-23-reports-page.md`** (done 2026-12-23) | A5, A7 | none (Unknown #11 closed by D20) |
| A8 Patient PDF | §10. **Plan: `2026-12-24-patient-pdf.md`** (done 2026-12-24) | A7 | none (Unknown #10 closed by D21) |
| A9 Frontend port | §x.7 rows + PR #119–#121. First piece, the patient's access log, **plan: `2026-12-24-patient-access-log.md`** (done 2026-12-24). Second piece, the administrator's access log, **plan: `2026-12-24-admin-access-log.md`** (done 2026-12-24). Third piece, printing one visit, **plan: `2026-12-24-visit-printing.md`** (done 2026-12-24). Fourth piece, the staff pages and password links, **plan: `2026-12-24-staff-pages.md`** (done 2026-12-24) | A2… | Mock mode must be impossible in a production build (PR #121). |
| A10 Doctor-credential gate | PR #117, `CredentialCleanupService` (with `@SchedulerLock`) | A1, A4 | Unknown #6: no grace period, and no `enabled` switch in prod. |
| A11 Release hardening | resilience4j tests (SEC-R14), OpenAPI spec + `ApiDocsSecurityTest` (SEC-R15), `AuthorizationNegativeIT` (26), `PreProductionVerificationIT` / `FinalVerificationIT`, ZAP scan, two-account IDOR retest, backup restore test | A1–A10 | — |

**Unassigned:** Unknown #3, data export (`/api/v1/export/**`). It isn't in any phase until scoped, and it conflicts with SEC-R5 (ADMIN has no clinical read).
**Closed:** Unknown #7 by D8, Unknown #18 (Redis in Beta) by D4, Unknowns #5, #13, #14 and #15 by D10, D11, D12 and D9.

## Track B — Design contract (after Beta port)

Source of truth: the design handoff docs. Every endpoint there is a *proposed* contract, so each B phase starts by writing `openapi.json` for its slice.

| Phase | Content | Source | Blocker |
|---|---|---|---|
| B1 Unified login | One identifier field (email, phone, user_code or username), uniform 401, lock keyed on hash(identifier), facility picked *after* the password | AUTH-CONTRACT §0–1 | Q-B1/Q-B2 (silent per-account counter), Q-P1 lock schedule |
| B2 OTP second factor + recovery | Login OTP, SMS+email recovery codes | AUTH-CONTRACT §1, §3 | **SMS provider (BLOCKED)**, Q-C2 |
| B3 Patient self-signup + platform consent | S1–S6, new `platform_consent` entity | AUTH-CONTRACT §2 | Q-L1…Q-L5 (legal text, Law 151/2020) |
| B4 Doctor signup + facility applications | Syndicate card upload, 4-step facility application, status screens | HANDOFF-BASIC §1, §4 | Q-P9, file storage (S3, encrypted, EXIF strip, AV scan) |
| B5 Attachments | 8 kinds, patient/doctor upload, visibility per item | HANDOFF-BASIC §2, §4 | Storage + virus scan + signed URLs |
| B6 Patient shares | Cross-facility read-only access with an SMS code, valid one year | HANDOFF-BASIC §4 | SMS provider |
| B7 Settings | Account, sessions, 2FA, notifications, facility users (`LAST_ADMIN`) | HANDOFF-BASIC §1 | — |
| B8 Appointments + visit from queue | Visits workspace | VISITS-HANDOFF.md | `openapi.json` for group 2 |

## Cross-cutting rules (every phase)

- All paths stay under `/api/v1`. Every endpoint is either `@PreAuthorize` or on the public allowlist (enforced by `AuthorizationCoverageTest`).
- Errors return **codes**, never display strings (AUTH-CONTRACT §0).
- No plaintext national ID in any column, log, URL or response.
- Tests are ported along with the code. A rule marked ⚠️/❌ in the checklist gets a new test in the phase that ports it.
