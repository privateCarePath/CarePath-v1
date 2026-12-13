# CarePath site box (hospital modules M0–M6: foundation, admissions, rounds/orders/results, nursing, billing and discharge, price lists and contracts, theatre and pharmacy)

> This folder is the box installed at each hospital and clinic. It was the `hospital` branch until December 2026; the cloud hub is in [`../hub`](../hub) and the overview in the [root README](../README.md). Commands below run from this folder.

The inpatient edition of CarePath: sign-in, departments, a per-screen permission matrix, the app shell
and the first real screen (bed board). Built as a modular monolith so later milestones (admissions,
orders, nursing, accounts) slot in as new packages, not new services.

| Part | Stack |
|---|---|
| backend/ | Java 17, Spring Boot 3.5, Spring Security (JWT in HttpOnly cookies), JPA, Flyway, PostgreSQL 16 |
| frontend/ | React 19, TypeScript, Vite, React Router, Arabic RTL, installable (PWA manifest) |
| infra | Docker Compose, nginx with CSP/HSTS, GitHub Actions (tests, gitleaks, Trivy) |

## Run it locally

```bash
cp .env.example .env            # fill CP_DB_PASSWORD and CP_JWT_SECRET (openssl rand -base64 48)
echo CP_PROFILE=dev >> .env     # demo hospital + one user per department
deploy/make-certs.sh localhost 127.0.0.1                 # HTTPS (installs nothing; trust certs/ca.crt to avoid warnings)
age-keygen -pq -o backup.key && echo CP_BACKUP_RECIPIENT=$(grep -o 'age1[0-9a-z]*' backup.key) >> .env
mkdir -p backups && sudo chown 70 backups                # the backup container runs as uid 70
docker compose up --build
```

Open https://localhost. Dev users: `admin`, `reception`, `doctor`, `nurse`, `finance`, `pharmacy`,
`lab`, `outpatient`, and `reception.nurse` (two departments, so it sees the department picker).
Dev password: `Dev-Only-123`. The dev profile never runs with `CP_PROFILE=prod`.

Without Docker: run PostgreSQL, then `cd backend && mvn spring-boot:run -Dspring-boot.run.profiles=dev`,
and `cd frontend && npm install && npm run dev` (Vite proxies `/api` to :8080).

## Tests

```bash
cd backend && mvn verify        # unit tests + Testcontainers integration tests (needs Docker)
# Docker 29+: if Testcontainers says "client version 1.32 is too old", run once:
#   echo "api.version=1.44" > ~/.docker-java.properties
cd frontend && npm test && npm run build
```

`AdmissionFlowIT` covers: admit → bed occupied and shown on the board, one bed one patient, one patient one bed,
same `Idempotency-Key` → same admission, transfer → old bed to cleaning with history, occupied bed can't be freed by
hand, cancel within 24 h, nurse can view but not admit, clinic request reaches reception and closes on admission,
another hospital's patient → 404, contract admission needs a contract.

`SecurityFlowIT` covers: anonymous → 401, generic login error, CSRF required, `/me` returns only the
department's permissions, nurse → 403 on users, another hospital's bed → 404, refresh-token reuse
revokes the sign-in, lockout after 5 wrong passwords, security headers.

## How permissions work

- A user belongs to one or more **departments**. Each sign-in is scoped to **one** active department
  (claim `dept` in the access token). Switching department issues new tokens.
- Each hospital has its own copy of the **matrix** `department × screen × {VIEW, EDIT, APPROVE}`
  (`department_permissions`), seeded from `default_permissions` (Flyway V2). See `docs/permissions.md`.
- Every endpoint declares what it needs:
  `@PreAuthorize("@perm.can(authentication, 'BEDS', 'VIEW')")`. The server is the only authority; the
  frontend uses `GET /api/v1/me` just to build the menu and hide screens.
- Admins edit the matrix with `PUT /api/v1/admin/departments/{dept}/permissions`. ADMIN can never
  remove its own `USERS.EDIT`.
- Every query is scoped by `hospital_id`; another hospital's id returns 404. A Hibernate filter adds
  the same condition as a second guard.

## Security choices

Access token 15 min + rotating refresh token 12 h (hash stored, reuse revokes the family), both
HttpOnly/SameSite=Strict, Secure in prod. CSRF via `XSRF-TOKEN` cookie + `X-XSRF-TOKEN` header.
BCrypt(12), lockout 15 min after 5 failures, one generic login error, constant-time path for unknown
users. Bucket4j limits per IP (auth 10/min, API 300/min). New users get a single-use 30-minute
password set-up token, never a password chosen by the admin. Audit log for sign-ins, user and
permission changes, bed status (no secrets or clinical content). Errors never include stack traces.

## Before the first real hospital

- [ ] Move rate-limit buckets and the permission cache to Redis before running more than one backend
- [ ] TLS at the edge (Cloudflare or a load balancer) and `CP_ALLOWED_ORIGINS` set to the real domain
- [ ] Nightly `pg_dump` + an actual restore test
- [ ] OWASP ZAP baseline scan against staging; two-account IDOR retest
- [ ] Alerts on repeated `LOGIN_FAILED` and on 5xx rate

## M1: admissions (done)

| Screen | What it does | API |
|---|---|---|
| لوحة الأسرّة | Live board with counts, the patient in each bed, "cleaning done", "admit here", "move bed" | `GET /api/v1/wards`, `PATCH /api/v1/beds/{id}/status` |
| دخول مريض | 3 steps: find or register the patient, pick a free bed, doctor/reason/payer. Clinic requests appear on top | `GET/POST /api/v1/patients`, `POST /api/v1/admissions` (+ `Idempotency-Key`), `POST /api/v1/admissions/{id}/cancel` |
| النقل والحجز | Pick the inpatient, a free bed, a reason. The old bed goes to cleaning; history is kept | `GET /api/v1/admissions`, `POST /api/v1/admissions/{id}/transfers` |
| طلب دخول | Clinic or doctor asks reception to admit a patient | `GET/POST /api/v1/admission-requests`, `POST /api/v1/admission-requests/{id}/cancel` |

Rules enforced on the server: a bed holds one patient and a patient holds one bed (row locks + partial unique
indexes), only FREE beds can be assigned, OCCUPIED is never set by hand, cancelling is allowed only in the first
24 hours, file and admission numbers are per hospital and never repeat.

## M2: rounds, orders, results (done)

| Screen | Who | What it does | API |
|---|---|---|---|
| مرور الطبيب | doctors write, nurses read | Pick an inpatient; tabs for round notes (append-only), medications (prescribe / stop), orders, results; "new results" panel on top | `GET/POST /api/v1/admissions/{id}/rounds`, `GET/POST /api/v1/admissions/{id}/prescriptions`, `POST /api/v1/prescriptions/{id}/stop`, `GET /api/v1/results/unacknowledged`, `POST /api/v1/orders/{id}/acknowledge` |
| الطلبات | doctors order; nurses, reception, finance, lab view | Tick tests from the catalog (lab / radiology / procedures), priority, one request | `GET /api/v1/catalog/services`, `POST /api/v1/admissions/{id}/orders` (+ `Idempotency-Key`), `POST /api/v1/orders/{id}/cancel` |
| النتائج | lab enters and approves; doctors, nurses view | Worklist in three steps: receive sample → enter values (unit and normal range shown, LOW/HIGH flagged) → approve | `GET /api/v1/orders/queue?category=`, `POST /api/v1/orders/{id}/sample-received`, `POST /api/v1/orders/{id}/results`, `POST /api/v1/orders/{id}/results/approve` |

Rules enforced on the server: doctors and nurses never see values before the lab approves them; approved results
cannot be edited; an order can be cancelled only before its sample arrives; the worklist puts STAT before URGENT
before ROUTINE; orders, notes and prescriptions are only added to patients still inside; Arabic digits and the
Arabic decimal sign (٩٫١) are stored as 9.1. Each new hospital gets the default catalog (17 tests and procedures,
Flyway V5); the adult reference ranges in it are general values that each hospital's lab should review.

`ClinicalFlowIT` covers the full order → sample → result → approve → acknowledge cycle, who may do each step,
cancel rules, locked approved results, idempotent ordering, notes and prescriptions, and tenant isolation.

## M3: nursing and nutrition (done)

| Screen | Who | What it does | API |
|---|---|---|---|
| وردية التمريض | nurses record, doctors view | Ward and shift (DAY 08-20, NIGHT 20-08 Cairo); each patient's doses as overdue / due / upcoming / given / not given; give, not-give with a preset reason, undo own record within an hour; as-needed (PRN) doses | `GET /api/v1/wards/{id}/mar?date=&shift=`, `POST /api/v1/prescriptions/{id}/doses`, `POST /api/v1/doses/{id}/void` |
| تسجيل التمريض | nurses and reception record, doctors view | Vital signs (plausibility limits, adult LOW/HIGH flags), fluid intake/output with the 08-08 balance, nursing notes | `GET/POST /api/v1/admissions/{id}/vitals`, `/fluids`, `/nursing-notes` |
| التغذية | doctors and nurses edit, admin views | Ward meal sheet: each patient's diet, breakfast / lunch / dinner delivered or refused; counts per diet for the kitchen | `GET /api/v1/wards/{id}/meals`, `GET/POST /api/v1/admissions/{id}/diet`, `POST /api/v1/admissions/{id}/meals` |

How doses are scheduled: prescriptions now carry a fixed frequency (once, every 4/6/8/12/24 hours, or as needed).
The first dose is due at the hour the drug was prescribed, then every N hours until the course ends or the drug is
stopped. Dose times are computed, never stored; only what the nurse records is stored. A dose can be recorded from
one hour before its time, once; a mistaken record is voided (kept, marked VOIDED) only by the same nurse within an
hour. A fasting (NPO) patient cannot be served a meal. The vital-sign flags use general adult thresholds.

`NursingFlowIT` covers giving and correcting doses, skip reasons, invalid and too-early times, PRN doses, who may
record what, vital-sign flags and limits, fluid balance, diet and NPO meals, nursing notes and tenant isolation.

## M4: patient account, payments, discharge (done)

| Screen | Who | What it does | API |
|---|---|---|---|
| حساب المريض | reception and finance view, finance adds items | Bill grouped by stay / tests / other items, discounts, payments, totals; printable invoice | `GET /api/v1/accounts`, `GET /api/v1/admissions/{id}/account`, `POST /api/v1/admissions/{id}/charges`, `POST /api/v1/charges/{id}/void` |
| الماليات | reception and finance take money, finance approves | Deposit / payment (+ `Idempotency-Key`, receipt number), refund, discount requests and the approval queue, today's cash by method | `POST /api/v1/admissions/{id}/payments`, `POST /api/v1/payments/{id}/void`, `POST /api/v1/admissions/{id}/discounts`, `GET /api/v1/discounts/pending`, `POST /api/v1/discounts/{id}/approve`, `GET /api/v1/cashier/day` |
| خروج مريض | doctor writes the order, reception completes | Checklist (doctor's order, no tests in progress, no discount waiting, cash bill settled), discharge order form, completion, printable discharge summary | `GET /api/v1/discharges`, `GET /api/v1/admissions/{id}/discharge-checklist`, `POST /api/v1/admissions/{id}/discharge-order`, `POST /api/v1/admissions/{id}/discharge` |

Billing rules: bed nights follow the hotel rule (one night per change of Cairo date, at least one, each night at the
class of the bed held at midnight) and are computed while the patient is inside, then written down at discharge.
A test is charged once, when its sample (or the patient) reaches the lab or radiology, at the price of that moment.
Lines are voided with a reason, never edited. Refunds need finance and cannot exceed the overpayment. Discounts up
to 10% or 500 EGP are approved at once (`carepath.billing.*`), larger ones wait for finance. Completing a discharge
freezes the bed nights, stops every active medicine, sends the bed to cleaning and closes the admission.

The starting prices are placeholders (FIRST 1,500, SECOND 800, ICU 4,000, SUITE 3,000 EGP a night, and a price per
test); since M5 they live in the hospital's cash price list, where finance changes them.

`BillingFlowIT` covers bed nights, order charges, manual items, idempotent deposits, refund limits, discount
approval, the full discharge checklist and completion, and who may see a bill.

## M5: price lists, contracts, payer / patient split, claims (done)

| Screen | Who | What it does | API |
|---|---|---|---|
| قوائم الأسعار | finance (edit and approve) | Each list has numbered versions. A change is a new version from a date (today or later); it applies only after approval and never to items already charged. Items left out of a new version keep their price. Each hospital starts with a cash list built from the default prices | `GET/POST /api/v1/price-lists`, `GET /api/v1/price-lists/{id}?version=`, `POST /api/v1/price-lists/{id}/versions`, `POST /api/v1/price-list-versions/{id}/approve\|reject` |
| التعاقدات | finance; reception reads the list when admitting | Insurer / company / syndicate: price list, coverage %, contract discount %, optional cap per admission, validity dates, excluded items the patient pays in full. Claims tab: what each payer owes per discharged patient, and recording what arrived (cheque or transfer number, short payments shown) | `GET/POST/PUT /api/v1/contracts`, `GET /api/v1/claims`, `POST /api/v1/claims/{id}/settle` |
| دخول مريض | reception | A contract admission picks a contract that is active and valid today (no free text) | `POST /api/v1/admissions` with `contractId` |
| طلب تحاليل وأشعة | doctor | Shows what the selected tests will cost the patient and the payer before sending | `POST /api/v1/pricing/quote` |

How a line is split: price from the admission's list at that moment (falling back to the cash list) → contract
discount → the payer covers its % of the rest → the patient pays the remainder. Excluded items, and manual items
marked "patient only", are the patient's in full. Each line stores its split, so changing a contract later doesn't
rewrite old bills. If the payer's total passes the cap, the excess moves to the patient. Hospital discounts reduce
the patient's share. At discharge the patient's share must be settled (cash and contract alike), and the payer's
share becomes a claim.

`PricingFlowIT` covers the opening cash list, who may see and change prices, no back-dated versions, an approved
change applying only to new charges, the split with an exclusion and the order estimate, the cap, discharge
blocked until the patient's share is paid, the claim and its settlement, and admission needing a usable contract.
`TermsTest` checks the arithmetic, including rounding that always adds back to the line amount.

## M6: operating theatre and inpatient pharmacy (done)

| Screen | Who | What it does | API |
|---|---|---|---|
| العمليات | doctors book, start, finish, postpone and sign; nurses, reception, finance see the schedule | Day schedule by room; booking that refuses a room or a patient already taken at that time; surgery and anaesthesia consents (needed to start); finishing charges the procedure; postponing keeps the reason and can book a new slot; operation report signed by whoever saves it, corrections are new versions | `GET /api/v1/operations?date=`, `/rooms`, `/procedures`, `/postponed`, `/{id}`, `POST /api/v1/operations` (+ `Idempotency-Key`), `POST /{id}/consents\|start\|finish\|postpone\|reports` |
| الصيدلية (pharmacy) | the pharmacy dispenses, receives returns and stock | Ward requests queue, dispense panel with stock and the patient's price / share, returns to receive, shortages; stock tab with batches, expiry, receiving and count corrections | `GET /api/v1/pharmacy/requests[/{id}]`, `POST /pharmacy/requests/{id}/dispense`, `GET /pharmacy/stock`, `POST /pharmacy/drugs/{id}/batches`, `POST /pharmacy/batches/{id}/adjust`, `GET /pharmacy/returns`, `POST /pharmacy/returns/{id}/receive` |
| الصيدلية (ward) | nurses | Pick a patient: a day's supply proposed from active prescriptions minus what is on the ward; send it; send back unused units | `GET /api/v1/admissions/{id}/dispense-proposal`, `POST /admissions/{id}/dispense-requests` (+ `Idempotency-Key`), `GET /admissions/{id}/dispensed`, `POST /pharmacy/lines/{id}/returns`, `POST /pharmacy/requests/{id}/cancel` |
| مرور الطبيب | doctors | Medicines are picked from the pharmacy's list (with what is in stock); anything else can still be typed and is marked "from outside" | `GET /api/v1/pharmacy/drugs` |
| وردية التمريض | nurses | Each medicine shows the units on the ward, or a reminder to request more (never a block) | `GET /api/v1/wards/{id}/mar` (`onWard`) |

Rules: room bookings are made one at a time per room (row lock), so two people can't take the same slot; one
operation runs per room. Stock leaves the earliest-expiring usable batch first; expired batches are never
dispensed and stock is never back-dated on receipt. Each dispensed line is charged once at the list price of that
moment and split by the admission's contract; a received return puts units back (latest expiry first) and replaces
the line on the bill with the remaining quantity, keeping the voided line visible. Every stock change is written to
`stock_movements`. One waiting request per patient. Units on the ward = dispensed − sent back − doses given since
the first dispensing, assuming one unit per dose. Discharge now waits for booked or running operations and closes
any request the pharmacy hasn't dispensed. Price lists and contracts accept operations and medicines (groups
"عمليات" and "أدوية"). The 8 procedures and 12 medicines, and their prices, are placeholders for each hospital to
replace.

`OperationsFlowIT` covers room and patient clashes, idempotent booking, past times, consents before start, the
procedure charge, versioned reports, postponing and re-booking the freed slot, the discharge check, permissions and
another hospital's data. `PharmacyFlowIT` covers the day's-supply proposal, one open request, earliest-expiry
dispensing, the drug charge, the units shown in the nurses' round, refusing more than is in stock, expiry on
receipt, returns (limits, restock, credit) and permissions. `FefoTest` checks the allocation and the daily units.

## Running at a hospital

See [docs/go-live.md](docs/go-live.md): server, HTTPS with the hospital's own certificate authority, encrypted
nightly backups and restores, and what to check before go-live. The **Deploy check** workflow proves on every push
that HTTPS, the backup and a full restore work.

## Load and security test

The **Load and security test** workflow (run it from the Actions tab, or push to a `perf/...` branch) starts the
whole system as one server would run it, capped at 4 CPUs and 8 GB, fills it with a year of a 200-bed hospital and
1,000 staff accounts (`perf/seed.sql`), and plays a real working day with `perf/load.js`: every virtual user is one
person with their own login doing their real work, from admission to discharge. Modes: `day` (pass/fail),
`ceiling` (how many staff before it slows), `soak` (long run for leaks) and `smoke`. Afterwards `perf/integrity.sql`
checks that beds, stock, bills and the audit log are still correct, and a `day` run also gets an OWASP ZAP baseline
scan. The report is on the run's summary page; files are in the `perf-and-security` artifact.

To test on the hospital's own server before go-live, see [docs/load-test.md](docs/load-test.md).

Last runs (Dec 2026), on GitHub's 2-CPU, 7 GB machine shared by the app, the database and the load generator:

| Run | Result |
|---|---|
| Day: 100 staff, then 200 in a surge | p95 18 ms normal, 17 ms surge, 0.00% errors; 125 admissions, 90 discharges in 21 min |
| Ceiling at a human pace: 100 to 800 staff | still fast at 800 (p95 44 ms, no errors); the 1,000 test accounts were the limit |
| Ceiling at a faster pace | fast up to the load of about 1,300 staff; past that both CPUs are full |
| Same, with overload protection | at 2,700 to 5,300 staff-equivalent: errors 0.8-1% (were 6-19%), served requests p95 1.3-1.8 s (were 5-11 s), useful work held at about 130 requests/s (fell to 105) |
| Soak: 100 staff for 1 hour | p95 21 ms, no errors, app memory flat (630 MB, +0%), 390 silent session refreshes |

Every run passed the data check: no bed or patient admitted twice, stock and bills add up, audit log complete.

The scan is a gate: any ZAP failure or new warning fails the run. Three informational findings are accepted in
`perf/zap-rules.tsv` with their reasons. The run also fails if a page, a script file or an API response lacks the
security headers, or if the page or any API response can be stored by a browser (`no-store`).

Request limits: logins 60 per minute per IP address (`CP_LOGINS_PER_MINUTE`), signed-in requests 600 per minute
per session (`CP_SESSION_PER_MINUTE`), anything else 600 per minute per IP (`CP_ANON_PER_MINUTE`). Staff behind
one hospital address no longer share one allowance; password guessing is also stopped per account (5 tries,
15 minutes).

## Milestones

M0 foundation → M1 admissions, beds, transfers (done) → M2 rounds, orders, results (done) → M3 nursing,
nutrition (done) → M4 patient account, payments, discharge (done) → M5 contracts, price lists (done) → M6 operations,
pharmacy (done) → M7 reports, devices, subscription, data import.
