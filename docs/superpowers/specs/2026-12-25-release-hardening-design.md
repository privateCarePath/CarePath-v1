# Release hardening (A11): design

The owner chose "Fix and prove it" on 2026-12-25 and approved this design the same day.

## Why

CarePath is about to hold real patients' records. Two things have to be true first: no known hole is open,
and the promises the project makes (a clinic sees only its own patients, nothing private in the logs, a
backup really comes back) are checked by a machine, not remembered by a person.

A scan on 2026-12-25 found one hole that a visitor can reach. `POST /api/v1/facilities/search` needs no sign-in
and takes `lat`, `lng` and `radius_km`. Sent as a very long text, one of them makes jackson-core 2.21.4 slow
(CVE-2026-89407), in a time that grows with the square of its length: 8,000 characters took half a second on this
project's own request class, and 125,000 took 77 seconds. With jackson-core 2.21.10, 125,000 took 9 ms.

*Corrected while building:* the first version of this page said that nginx lets 128 KB through, as if the 77
seconds could be reached. They can't. `RateLimitFilter` has refused bodies over 8 KB on the public addresses since
2026-11-30, and limits how often one address may ask. One request could cost about half a second, so the hole
is a small one: many addresses together could keep the server's two cores busy. It is still worth closing.

## Goals

- Close that hole twice: with the fixed library, and by refusing text where a number belongs.
- No known serious hole in any library or image, unless it is written down why it can't reach CarePath.
- Every endpoint is tried as nobody, as the wrong kind of user, in the wrong role, and from another clinic.
- One command, and one button on GitHub, that proves the real setup before a release.

## Not goals

- **Spring Boot 4.** Free fixes for 3.5 ended on 2026-06-30, so the move is the next piece of work, with its own
  design. The checks here are its safety net.
- **resilience4j** (old SEC-R14). Requests are already limited per person and per address, and the PDF has
  its own limit. What a crowd does to one small server stays open: a load test is added to `docs/LATER.md`.
- **An OpenAPI file** (old SEC-R15). `docs/api/contract.txt` and `ApiContractTest` do that job.
- **The old log masker** (old SEC-R11). It hides what it recognises. Here nothing private is logged at all,
  and REL-7 proves it.
- Dashboards and alerts. They stay in `docs/LATER.md`.

## Approaches

| | What | Trade-off |
|---|---|---|
| **1. Fix and prove it (chosen)** | Libraries and limits first, then the missing checks, then Spring Boot 4 on its own | The hole closes soonest, and the big upgrade is guarded |
| 2. Spring Boot 4 first | Supported versions sooner | A large change with no new checks behind it, and the hole stays open meanwhile |
| 3. Port the old list | Closest to the old project | Repeats existing tests, adds a library with little use, misses the hole |

## Pull request 1: close the holes

- **REL-1. Fixed versions**, set in `pom.xml` over what Spring Boot 3.5.16 brings: Jackson at least 2.21.7,
  Tomcat 10.1.62, Netty 4.1.137, the Postgres driver 42.7.12, Log4j 2.25.5. For each, the newest release that is at least
  two weeks old, as the file already does for others. Each line says it goes away with Spring Boot 4.
- **REL-2. A number is a number.** Text sent for a decimal field answers 400 without being read as a number,
  whatever the library does (except the words "NaN" and "Infinity", which Jackson knows by sight). The sign-in page sends only the clinic's name, so nobody notices. No JSON text may be longer than 20,000 characters
  (the longest field allowed is 10,000); longer answers 400.
- **REL-3. The build fails on known holes.** CI scans the two images it already builds, with Trivy:
  - serious or critical, in any library, fixed or not;
  - serious or critical, in the system packages, when a fix exists.

  A hole that can't reach CarePath goes in one file, `.trivyignore.yaml`, with the reason and an end date.
  After that date the build fails again. The first entries, all until 2027-03-31, are the ones that only Spring
  Boot 4 fixes, or nobody has:

  | Hole | Why it can't reach CarePath |
  |---|---|
  | CVE-2026-59414, Spring Boot matchers and a trailing slash | An address the actuator chain misses falls to the last chain, which denies it. REL-6 tests it |
  | CVE-2026-59282, Spring data binding | No request is bound to an object from its parameters |
  | CVE-2026-47889, Jetty and SameSite | Tomcat, not Jetty |
  | CVE-2026-47884, `XsltView` | No views |
  | CVE-2026-47890 and CVE-2026-59313, server-sent events | None are used |
  | CVE-2026-142242, JJWT and compressed encrypted tokens | Only signed tokens are accepted, and there is no key to decrypt with |

- **REL-4. The build fails on a leaked secret.** CI runs gitleaks over the whole history. Its 15 findings of
  today are checked one by one, and those that are test values are listed in `.gitleaksignore`.
- Both scanners are pinned by digest, need no account and send no code anywhere. Every CI job gets a time limit.
- The backend's build image goes back to Java 21. An update moved it to 26, against the rule in
  `.github/dependabot.yml`.

## Pull request 2: prove the release

- **REL-5. Every endpoint, tried the wrong way** (`EveryEndpointNegativeIT`). One table has a row for each
  endpoint: who may call it, a body that is valid, and whose record it names. The table is written by hand, not read
  from the code, so a wrong rule in the code shows. An endpoint with no row fails the test. For each row:
  - nobody signed in: 401;
  - each other kind of user (staff, patient, operator): 401;
  - each staff role that isn't listed: 403;
  - the right role from another clinic, or another patient, naming this record: 404;
  - the right caller: none of these. Without this last one, the 404s would prove nothing.

  The other clinic's doctor has a verified licence, so that the licence check isn't what refuses them. Public
  endpoints are listed as public and are the only ones without a 401.
- **REL-6. The actuator can't be found by guessing.** `/actuator`, `/actuator/`, and each endpoint with a
  slash at the end answer nothing without the monitoring password.
- **REL-7. Nothing private in the logs** (`LogPrivacyIT`). One run through the whole product, with the
  production log settings: a clinic is opened, staff join, a doctor's licence is checked, a patient is
  registered, found and seen, the patient signs in and disputes, and several requests go wrong on purpose. Every name, mobile,
  email, national ID, diagnosis, note, registration number, password, code and token used is unusual text. None may
  appear in anything logged.
- **REL-8. Unsafe settings stop the start**, everywhere but `dev` and `test`:
  - `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` is empty. Tomcat would then believe any private address about who the
    visitor is, and the sign-in limits could be dodged. `deploy/server` already sets it.
  - an allowed web origin contains `*`.
- **REL-9. Spent sign-in rows are deleted each night.** They hold no patient data and nobody reads them.
  - Refresh tokens (staff, patient, operator) and emailed reset links: 30 days after they expire.
  - Links from an administrator or the desk: only once used or replaced, and 30 days after they expire. An open
    one stays however old it is, because the staff and patient pages show it as expired.
  - Failed sign-in counts: 7 days after the last failure, and never while a lock runs.

  The app's database user still can't delete anything. Migration V20 adds one database function, owned by the
  owner role, that deletes exactly these rows and takes no arguments; the app may only call it. It runs at 03:30
  Cairo time under a `@SchedulerLock`, and logs only how many rows went.
- **REL-10. Restoring is one command.** `deploy/server/restore.sh <file>` does what the README now asks a person
  to type while the server is down. It first shows which file and date it will restore, and goes on only
  after the word `restore` is typed (or `--yes`). It opens the backup before touching the database, so a wrong
  passphrase loses nothing.
- **REL-11. The release check** (`deploy/check/release-check.sh`, and a "Release check" button under
  Actions). On a fresh copy of the real setup, with made-up people:
  1. start everything, and go through the product by its API;
  2. back up, delete the database's disk, restore with `restore.sh`, sign in with the old password and read the
     same visit back;
  3. attack it with ZAP: the pages, and every request made in step 1, with each user signed in. Endpoints that
     step 1 didn't call are printed. Those that would sign the test users out or close their clinic are not attacked, and are
     listed too; REL-5 covers them.

  It fails on any finding of medium risk or higher that isn't in its list of accepted ones, each with a reason.
  It refuses to run where `deploy/server/.env` exists, so it can't touch a live server. The attack stops after
  20 minutes at most.

  The button is pressed by hand before a release. Steps 1 and 2 also run on a pull request that changes
  `deploy/server` or a migration.
- **REL-12. Written down.** The first run's results, and what was done about each finding, go in
  `docs/security/release-check.md`. The seven open SEC-R rows in `docs/port/PORT-CHECKLIST.md` get a tick with
  the test that proves them, or the reason they were dropped. The A11 list in `A0-CARRIES.md` is closed, and the README gets a
  "Before each release" list.

A hole found by these checks is fixed in the same pull request, test first. If one is large, it gets its own.

## What the owner does

- **On GitHub, once:** Settings, Code security: turn on Dependabot alerts, Dependabot security updates, secret
  scanning and push protection. The build check only runs when something is pushed; these also warn in a quiet
  week. All are free for a public repository.
- **Decide whether the repository should be public.** Today anyone can read it. The scan found no secret in it.
- **Before each release:** press "Release check", wait for green, then release.

## Risks

- **A new hole can turn an unrelated pull request red.** That is the point, but it interrupts. The way out is the
  update, or an entry with a reason and an end date.
- **Library versions newer than the ones Spring Boot 3.5.16 was tested with.** All are small updates of the same
  line, except Log4j (2.24 to 2.25), of which only the interface is used. The full suite, and the browser check of
  the sign-in page, run on them.
- **The sign-in page's clinic search is the one that changes (REL-2).** It is checked in the browser, in Arabic and
  English.

## Left to the builder

The shape of the endpoint table, the language of the release check's first step, and which of the attack tool's
rules run. No library is added to the application. No screen text changes.
