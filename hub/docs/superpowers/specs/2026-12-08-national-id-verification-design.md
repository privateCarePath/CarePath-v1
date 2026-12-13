# National-ID verification without keeping the ID — design

Status: draft for approval · 2026-12-08

## Why

A patient proves who they are by showing their **physical national ID card**.
CarePath must be able to trust that check, but must **not keep the card or the
number** in any form someone could read back: no picture, no encrypted copy, no
partial digits. Less identity data at rest means less to leak, and less to
justify under Egypt's Law 151/2020.

## Goals

- **Clinic check (method A), in v1.** A receptionist or clinic admin looks at the
  card in person, types the 14 digits from it, and confirms. This is the only
  method in v1.
- **Photo check (method B), later and optional.** The patient photographs the
  card and takes a selfie; an identity-checking provider confirms. Off in v1.
  When it's on, the patient chooses: **clinic first** (shown first and
  recommended), photo second.
- **Keep only the result.** What CarePath stores after a check: who was checked,
  how, by whom, where, when, and the outcome.
- **Still recognise one person across clinics** through the one-way fingerprint
  (HMAC of the number), so the same patient at two clinics is one person, and
  one person can't register twice.

## Non-goals

- Integrating a photo provider (method B is designed for, not built).
- Verifying doctors: they're checked by syndicate license (roadmap A10).
- Passports and other foreign IDs: v1 verifies Egyptian national ID cards only.

## Anti-goals (a failure even if it works)

- A card image, the full number, or any part of it at rest anywhere: database,
  logs, Redis, error messages, API responses, backups.
- Two people silently merged because a number was mistyped or reused.
- A patient marking themselves verified.

## Approaches considered

**How the card is checked**

| | Method | Trade-off | Chosen |
|---|---|---|---|
| A | In person at a clinic desk | Free, fits how clinics already work, the card never touches a server. The patient must visit once. | **Yes, v1** |
| B | Photo of the card + selfie through a provider | Works from home, but costs per check, adds a provider and may send images abroad. | **Later, optional**, offered after A |

**What is kept of the number** (decided by the user: option 1)

| | Kept | Trade-off |
|---|---|---|
| 1 | Only the fingerprint `HMAC-SHA256(NATIONAL_ID_PEPPER, number)` | Still matches one person across clinics and blocks duplicates. Can't be turned back into the number. |
| 2 | Nothing | Most private, but duplicates and cross-clinic matching become impossible |

**Where the result lives** (decided by the user: option 1)

| | Storage | Trade-off |
|---|---|---|
| 1 | Separate append-only `identity_verification` table, one row per check | History kept; method B adds rows with no schema change; audit-friendly like visits |
| 2 | Columns on `person` | Simpler, but every check overwrites the last, and B means changing it again |

## Design

### What changes in the database (new migration V4)

`person` loses everything that could give the number back:

| Column | Today | After |
|---|---|---|
| `national_id_hash` | HMAC fingerprint | **kept**, unchanged (D9) |
| `national_id_enc` | AES-GCM copy, reversible | **dropped** |
| `national_id_masked` | last 4 digits | **dropped** |
| `birth_governorate` | read from the number | **dropped** (nothing needs it) |
| `date_of_birth`, `gender` | read from the number | **kept**: the minors rule (D3) needs birth date, and both matter medically |

New table, insert-only (the app role gets SELECT and INSERT only):

```
identity_verification
  id              bigserial PK
  person_id       bigint  NOT NULL → person
  method          text    NOT NULL  CHECK in ('CLINIC','PHOTO')   -- PHOTO unused in v1
  outcome         text    NOT NULL  CHECK in ('VERIFIED','MISMATCH','IN_USE','REVOKED')
  facility_id     bigint  NULL → facility      -- where (CLINIC); null for PHOTO
  staff_role_id   bigint  NULL → staff_role    -- who (CLINIC or REVOKED)
  provider_ref    text    NULL                 -- provider's check id (PHOTO), never an image or number
  created_at      timestamptz NOT NULL default now()
  CHECK (method <> 'CLINIC' or (facility_id is not null and staff_role_id is not null))
  index (person_id, created_at desc)
```

A person **is verified** when their newest row is `VERIFIED`. A later `REVOKED`
row undoes it, and a new check verifies again.

### The clinic check (method A)

1. A receptionist or clinic admin opens the patient and chooses **Verify ID card**.
   They compare the card's photo and name with the person in front of them.
2. They type the 14 digits from the card. The number goes to the server once, over
   HTTPS, and is used only in memory.
3. The server:
   - validates the number (length, format, real birth date, century digit,
     governorate code, gender digit; the check digit stays behind the existing
     switch, ID-R2) and reads birth date and gender from it;
   - computes the fingerprint;
   - **person has no fingerprint yet** → if another person already has this
     fingerprint, stop with `NATIONAL_ID_IN_USE`; otherwise attach the fingerprint,
     set birth date and gender from the card, and write `VERIFIED`;
   - **person already has a fingerprint** → it must be the same, or stop with
     `NATIONAL_ID_MISMATCH`; if it matches, write `VERIFIED`;
   - writes a row for failures too (`MISMATCH`, `IN_USE`), never with the number.
4. The number is dropped. It appears in no log line, response, exception message,
   cache entry or `toString()`; the request DTO redacts it.

Who may verify: **RECEPTIONIST and ADMIN** of the clinic, within their own
facility (tenant rules as today). Doctors and nurses can't.

Who may revoke: a clinic **ADMIN**, by writing a `REVOKED` row (for example, a
check done on the wrong person).

Errors use fixed server messages (D7): `NATIONAL_ID_INVALID`,
`NATIONAL_ID_MISMATCH`, `NATIONAL_ID_IN_USE`.

### Abuse guard

`NATIONAL_ID_IN_USE` reveals that someone with that number exists in CarePath.
To keep that from being used to probe numbers: only clinic staff can call it,
every attempt is a row, and attempts are rate-limited per staff member on the
existing Redis limiter.

### What people see

- **Staff:** a badge on the patient, "ID verified · <clinic> · <date>" or
  "Not verified". Never digits.
- **Patient (portal, A7):** "Your identity was verified on <date> at <clinic>",
  or "Not verified yet: show your ID card at any CarePath clinic". When method B
  is on, a second, smaller choice: "Or verify with a photo".

### The photo check (method B), later

Off behind a switch (`carepath.identity.photo.enabled=false`) until a provider is
chosen with a data-processing agreement that Egyptian law allows. When on: the
provider receives the images, CarePath never stores them, the provider returns a
result and the number, and the server applies the same fingerprint rules as
above, writing `method = PHOTO` with `provider_ref`. No schema change is needed.

### What else this removes

- `NationalIdCipher`, its tests, and the `NATIONAL_ID_ENCRYPTION_KEY` secret
  (`RequiredSecrets`, `application*.yml`, `deploy/server/.env.example`,
  `docker-compose.yml`, the server README).
- Legacy **reveal identity** (ID-R5, ID-R18; `POST /patients/{id}/reveal-identity`,
  `POST /me/reveal-identity`) is **not ported**. Nothing can show the number back.
- Masked display (ID-R6's `national_id_masked`): replaced by the verified badge.

`NATIONAL_ID_PEPPER` stays and becomes the one identity secret: lose it and new
cards can no longer be matched to existing fingerprints. The server README's
backup note changes to say so.

No national ID is stored in any environment yet (patient registration, A4, isn't
built), so dropping the columns loses no data.

## When each part is built

| Step | When | What |
|---|---|---|
| 1 | Now | V4 migration, drop the cipher and its secret, `identity_verification` table, the verification service with its rules and tests, the rate limit |
| 2 | With A4 (patients) | Staff endpoint on a patient, plus the **Verify ID card** screen and the badge |
| 3 | With A7 (portal) | Portal status text. In-person **account linking (POR-R4) and verification become one desk action**: linking checks the card with these same rules |
| 4 | Later | Method B behind its switch, after a provider is chosen (`docs/LATER.md`) |

## Calls made in this design (not discussed, open to change)

- Applies to **patients**; doctors stay with license checks (A10).
- **Egyptian national ID only** in v1; patients without one stay "Not verified".
- **Doctors and nurses can't verify**; receptionists and clinic admins can.
- **Failed attempts are recorded**, without the number.
- **Clinic admins can revoke** a verification.
- **Registering a patient doesn't verify them by itself.** The registration form can
  offer "I checked the physical card", which writes the same `VERIFIED` row in the
  same step (A4).
- **Birth governorate is dropped.**
- **`identity_verification` is not tenant-scoped**, like `person` and
  `platform_admin_audit_log` (which also carries a `facility_id` without being
  tenant-scoped). A verification belongs to the person, across clinics. Staff
  reach it only through a patient of their own facility (tenant-scoped, A4);
  the portal reads only the signed-in patient's own rows.
- **Rows can't be changed or deleted**: the app role gets SELECT and INSERT only,
  like the audit log.
- **The verification rate limit fails closed** (503 when Redis is down), like
  login, because it guards a lookup by national ID.

## Left to the builder

Endpoint paths and DTO names, Java class names, the exact rate-limit numbers,
screen layout, and whether step 1's service is wired to an endpoint before A4
exists (it doesn't need to be).
