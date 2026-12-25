# Release hardening (A11): Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Close the known holes in the libraries, then prove by machine that a release keeps each clinic's records apart, private and restorable.

**Architecture:** Two pull requests from the same branch name, one after the other. Part 1 (Tasks 1 to 3) is version pins, two JSON rules and two scanners in CI. Part 2 (Tasks 4 to 10) adds tests, two start-up checks, a nightly clean-up through one database function, a restore script, and a release check that runs the real Docker setup. Part 2 starts from `main` after the owner merges Part 1.

**Tech Stack:** Java 21, Spring Boot 3.5.16, Postgres 16; Bash and Python 3 (standard library only) for the release check; Trivy, gitleaks and ZAP as pinned Docker images. No new dependency in the application.

**Spec:** `docs/superpowers/specs/2026-12-25-release-hardening-design.md`

## Global Constraints

- Rules REL-1 to REL-12 of the spec bind every task.
- Versions, each the newest release at least 14 days old: Jackson ≥ 2.21.7, Tomcat ≥ 10.1.62 (10.1 line), Netty ≥ 4.1.137.Final (4.1 line), Postgres driver ≥ 42.7.12, Log4j ≥ 2.25.5 (2.25 line).
- The longest JSON text is 20,000 characters.
- Scanner images are pinned by digest. Every CI job has `timeout-minutes`.
- `.trivyignore.yaml` entries have `statement` and `expired_at: 2027-03-31`. No entry without both.
- `carepath_app` gets no DELETE on any table. V20 is a new migration; V1 to V19 stay as they are.
- No screen text changes. `docs/api/contract.txt` must not change.
- No real secret, name or number in a test or script: everything is made up.
- Tests that pass at once must be shown able to fail: break the rule in the code, see red, put it back. Write what was broken in the ledger.
- A hole found by a new check is fixed test first in the same pull request, unless it is large; then it is written in the pull request and raised with the owner.

## Review Focus

1. A clinic name, note or address in Arabic of the longest allowed length still saves; only text over 20,000 characters is refused. (Task 1)
2. The table in `EveryEndpointNegativeIT` agrees with the code because it was copied from it: compare each row with what the endpoint is for, not with its annotation. (Task 4)
3. A second record named in the body or the query (`main_patient_id`, `file_no`) belongs to another clinic, while the one in the path doesn't. (Task 4)
4. The nightly clean-up runs while someone signs in, is locked out, or opens a link that has expired but isn't used. (Task 7)
5. `restore.sh` is given a wrong passphrase, a cut-off file, or a full disk: the live database is untouched and the app is running at the end. (Task 8)

---

# Part 1: close the holes (first pull request)

### Task 1: Fixed libraries and strict JSON

**Files:**
- Modify: `pom.xml` (properties `jackson-bom.version`, `tomcat.version`, `netty.version`, `postgresql.version`, `log4j2.version`)
- Create: `src/main/java/com/carepath/config/JsonLimits.java`
- Modify: `deploy/server/backend.Dockerfile` (build image back to `maven:3.9-eclipse-temurin-21`)
- Test: `src/test/java/com/carepath/web/JsonLimitsIT.java`

**Interfaces — produces:** `JsonLimits.MAX_TEXT = 20_000`; a `Jackson2ObjectMapperBuilderCustomizer` bean that sets the length and `coercionConfigFor(LogicalType.Float).setCoercion(CoercionInputShape.String, CoercionAction.Fail)`.

- [ ] **Step 1: Failing tests** in `JsonLimitsIT`, over HTTP with `MockMvc`:
  - `textForADecimal_is400`, for each of `lat`, `lng`, `radius_km`: `{"lat":"30.1","lng":31.2,"radius_km":5}` and so on to `/api/v1/facilities/search` answer 400 `MALFORMED_REQUEST`. With three real numbers it answers 200.
  - `textOver20000Characters_is400Malformed`: `name` of 20,001 characters answers `MALFORMED_REQUEST`; of 20,000, `VALIDATION_ERROR`.
  - `theLongestArabicNote_isSaved`: a visit with 2,000 Arabic letters of diagnosis and 10,000 of notes answers 201 and reads back equal.
  - `anIdSentAsText_stillWorks`: sign-in with `"facility_id":"<id>"` doesn't answer `MALFORMED_REQUEST` (only decimals are strict).
- [ ] **Step 2: Run** `mvn -q -B -Dit.test=JsonLimitsIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`. Expected: the first two FAIL (200, and `VALIDATION_ERROR`); the last two pass.
- [ ] **Step 3: Write `JsonLimits`**, with a comment that names CVE-2026-89407 and the public search.
- [ ] **Step 4: Set the versions.** One comment above them: why, the date, and that they go with Spring Boot 4. Put the build image back.
- [ ] **Step 5: Run** `JsonLimitsIT` and `ApiContractTest`. Expected: PASS, and `docs/api/contract.txt` unchanged. `mvn dependency:list` shows the five versions.
- [ ] **Step 6: Measure the hole again** with the project's own class and the new jars: a 125,000 character `lat` takes under 100 ms. Note it for the pull request.
- [ ] **Step 7: Commit** `fix(security): fixed libraries, and a number must be a number`

### Task 2: The build fails on known holes and leaked secrets

**Files:**
- Modify: `.github/workflows/ci.yml`
- Create: `.trivyignore.yaml`, `.gitleaksignore`

- [ ] **Step 1: Look at each of the 15 gitleaks findings** and write its fingerprint in `.gitleaksignore`, grouped under a comment that says what it is. One that isn't a made-up value stops the task: tell the owner.
- [ ] **Step 2: Build both images here** and scan them, without an ignore file: `trivy image --severity HIGH,CRITICAL --pkg-types library`, and again with `--pkg-types os --ignore-unfixed`, each with `--exit-code 1`. Expected: exit 1, and for the libraries only the seven holes in the spec's REL-3 table. Anything else is updated, or gets its own reason after reading its advisory.
- [ ] **Step 3: Write `.trivyignore.yaml`** with those entries and the spec's reasons. Check each reason in the code first (for example `grep` for `@ModelAttribute`, `SseEmitter`, `parseEncryptedClaims`).
- [ ] **Step 4: Run both scans again.** Expected: exit 0. With one `expired_at` set to yesterday: exit 1. With one entry removed: exit 1.
- [ ] **Step 5: Add to the `images` job:** `fetch-depth: 0`; a "No leaked secrets" step (gitleaks, `git`, `--redact`) before the builds; a "No known serious holes" step for each image after them. `timeout-minutes`: verify 20, frontend 10, images 20. The scanners run as `docker run` with a digest; Trivy gets the Docker socket and the ignore file, read only.
- [ ] **Step 6: Run the same commands from the workflow here**, then add a made-up key to a scratch commit in a copy of the repository: gitleaks exits 1.
- [ ] **Step 7: Commit** `ci: fail on known serious holes and leaked secrets`

### Task 3: First pull request

- [ ] **Step 1: Documents.** `docs/LATER.md`: a "Load test" row and a "Spring Boot 4" row (do it next; free fixes for 3.5 ended 2026-06-30). Roadmap: A11 points at this plan; a decision row D28 (resilience4j, the OpenAPI file and the log masker are not ported, and why).
- [ ] **Step 2: Full suites**, backend and frontend, as in `CLAUDE.md`. Expected: all pass.
- [ ] **Step 3: Browser check** of the staff sign-in page on the built app: clinic search by name, in `ar` and `en`, at 390 and 1280 pixels.
- [ ] **Step 4: Fresh reviewer** over the whole range, with Review Focus 1. Critical and Important fixed test first, then the full suite.
- [ ] **Step 5: Push and open a draft pull request.** It lists the owner's steps from the spec, and "Fresh review" with every finding.
- [ ] **Step 6: Stop.** Part 2 starts when the owner has merged this.

# Part 2: prove the release (second pull request)

### Task 4: Every endpoint, tried the wrong way

**Files:**
- Create: `src/test/java/com/carepath/security/negative/EndpointRules.java` (the table), `ClinicWorld.java` (one clinic with one of everything), `EveryEndpointNegativeIT.java`
- Modify: `AuthorizationCoverageTest` (its endpoint scan becomes package-visible in a small `EndpointScan` class that both use)
- Modify: `web/PatientFixtures.java`, `VisitFixtures.java`, `PortalFixtures.java` (made public, moved to `support`), and their users' imports

**Interfaces — produces:**
- `record Rule(String endpoint, Realm realm, Set<StaffType> roles, Function<ClinicWorld, Request> request, boolean namesARecord)`, where `Realm` is `PUBLIC, STAFF, PATIENT, OPERATOR`
- `ClinicWorld`: a verified clinic with an active member of each role; the doctor's licence is verified. A patient with a national ID, a portal account and a link to the clinic; a visit; a disputed visit; a file without an ID, and one that is linked; a pending member; a former member; a doctor whose licence waits, one whose licence is verified. For the operator: a waiting clinic whose first admin hasn't joined. `token(StaffType)`, `patientToken()`, `operatorToken()` are real JWTs from `JwtService`.

- [ ] **Step 1: Write the table by hand**, one row for each endpoint in `docs/api/contract.txt`, from what the endpoint is for. Two extra rows name a second record: `POST /patients/{id}/link` with the other clinic's `main_patient_id`, and `GET /clinic/access-log` with a `file_no` only the other clinic has.
- [ ] **Step 2: Write the tests:**
  - `everyEndpointHasARule`: the scan and the table hold the same set.
  - `nobody_is401`; `anotherRealm_is401`; `anotherRole_is403`, once for each role that isn't listed. `PUBLIC` rows are left out, and must match `AuthorizationCoverageTest.PUBLIC_ENDPOINTS`.
  - `anotherClinic_is404`: a second world's right role asks for the first world's record. For the portal, another patient.
  - `theRightCaller_getsIn`: not 401, 403, 404 or 400, each in a new `ClinicWorld`. 409 is allowed only where the row says so and why.
  - `noRefusalChangedAnything`: visits, patients, staff roles, licences and clinics of the first world are the same rows after the refusals as before.
- [ ] **Step 3: Run** the class. A failure is either a wrong row or a hole; decide from the spec of that feature, never by copying the annotation.
- [ ] **Step 4: Show it can fail.** One at a time: widen a `@PreAuthorize` on `VisitController`; drop the clinic check on a staff page; drop a row. Expected: red each time.
- [ ] **Step 5: Commit** `test(security): every endpoint, tried the wrong way`

### Task 5: Nothing private in the logs

**Files:**
- Create: `src/test/java/com/carepath/web/LogPrivacyIT.java`

- [ ] **Step 1: Write `theWholeProduct_logsNothingPrivate`** with `OutputCaptureExtension` and `@ActiveProfiles({"test", "prod"})` (the same overrides as `ProdProfileActuatorIT`), limits on, and `RecordingMail` for the codes and links. Everything goes over HTTP: open and verify a clinic; accept invites; send and verify a licence; register, look up, search and edit a patient; record, amend and void a visit; card check, link, portal setup, sign-in, dispute, answer, PDF; confirm an email; forget and reset a password. Then on purpose: a duplicate patient, a wrong password until locked, a wrong code, broken JSON around a diagnosis, a national ID with a wrong digit, an unknown field, another clinic's file, a database rule broken by SQL-level conflict (two registrations at once).
- [ ] **Step 2: Assert** that the output holds none of the values used: both people's names, mobiles, emails, the national ID (also with Arabic digits), diagnosis, notes, amendment, dispute text, registration number, each password, code, raw token, JWT and refresh cookie. And that it holds a line the test logged itself, so an empty capture can't pass.
- [ ] **Step 3: Run.** A leak is fixed where it is logged.
- [ ] **Step 4: Show it can fail:** log a patient's name in `PatientService` at INFO. Expected: red.
- [ ] **Step 5: Commit** `test(privacy): the whole product logs nothing private`

### Task 6: Unsafe settings stop the start, and the actuator can't be guessed

**Files:**
- Modify: `config/RequiredSecretsEnvironmentPostProcessor.java`, `config/MissingSecretException.java` (it names `deploy/server/README.md`, not DEPLOYMENT.md)
- Modify: `deploy/cloudflare/README.md` (its example sets the proxy address)
- Test: `RequiredSecretsEnvironmentPostProcessorTest`, `ActuatorSecurityIT`, `ScheduledLockProxyIT`; `ProdProfileActuatorIT` and `LogPrivacyIT` set the new value

- [ ] **Step 1: Failing tests:**
  - `withoutTheProxyAddress_refusesToStart`: `server.tomcat.remoteip.internal-proxies` missing or blank under `prod`; the message names `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES`. Under `dev` it starts.
  - `aWildcardOrigin_refusesToStart`: `*`, `https://*.example.com`, and one hidden in a list. An empty list and `http://localhost:8080` start.
  - `actuatorPathsWithASlash_giveNothing` in `ActuatorSecurityIT`: `/actuator`, `/actuator/`, `/actuator/info/`, `/actuator/prometheus/`, `/actuator/health/liveness/` answer 401, 403 or 404 without the password.
  - `ScheduledLockProxyIT` also asserts `lock_until > now()` (carried from A0).
- [ ] **Step 2: Run** them. Expected: the start-up tests FAIL. The actuator and lock ones may pass at once; show each can fail.
- [ ] **Step 3: Write the two checks** after `RequiredSecrets.validate`.
- [ ] **Step 4: Run** the four classes and `ForwardedHeader*IT`. Expected: PASS. `docker compose config` still has the setting.
- [ ] **Step 5: Commit** `feat(config): refuse to start with an unsafe proxy or origin`

### Task 7: Spent sign-in rows are deleted

**Files:**
- Create: `src/main/resources/db/migration/V20__purge_spent_credentials.sql`, `src/main/java/com/carepath/service/CredentialCleanupJob.java`
- Modify: `repository/RefreshTokenRepository.java`
- Test: `migration/V20PurgeSpentCredentialsIT.java` (on `AppRoleIntegrationTest`), `service/CredentialCleanupJobTest.java`, `AppRoleGrantsIT`

**Interfaces — produces:**
- SQL `purge_spent_credentials() RETURNS TABLE (sessions bigint, links bigint, lockouts bigint)`, `LANGUAGE sql` or `plpgsql`, `SECURITY DEFINER SET search_path = public, pg_temp`; EXECUTE revoked from PUBLIC, granted to `carepath_app` if the role exists
- `CredentialCleanupJob.run()`: `@Scheduled(cron = "0 30 3 * * *", zone = "Africa/Cairo")`, `@SchedulerLock(name = "CredentialCleanupJob.run")`

- [ ] **Step 1: Failing tests**, as the app's database user:
  - `sessions`: a refresh token of each kind (staff, patient, operator) 31 days past its end goes; 29 days stays; a revoked one that hasn't reached its end stays.
  - `links`: a used and a replaced `invite_token` and `patient_setup_token` 31 days past their end go; an **open** one 400 days past stays; a `password_reset_link` 31 days past goes, open or not.
  - `lockouts`: last failure 8 days ago goes; 6 days stays; 8 days with `locked_until` in the future stays; a row with no failure time goes.
  - `theAppStillCannotDelete`: `DELETE` on each of these tables is refused. In `AppRoleGrantsIT`: the role holds DELETE on no table, and may call no other function that runs as its owner.
  - `theStaffPageStillShowsAnExpiredInvite` after a run.
  - `aFailure_isLoggedWithoutItsText_andDoesNotStopTheNextRun` in `CredentialCleanupJobTest`; the lock name passes `ArchitectureTest`.
- [ ] **Step 2: Run.** Expected: FAIL, the function does not exist.
- [ ] **Step 3: Write V20, the repository method and the job.** Log one line: the three counts.
- [ ] **Step 4: Run** the three classes, `ArchitectureTest`, `RefreshTokenReuseIT`, `InviteIT` and `ClinicStaffIT`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(auth): delete spent sign-in rows each night (V20)`

### Task 8: Restoring is one command

**Files:**
- Create: `deploy/server/restore.sh`
- Modify: `deploy/server/README.md` ("Restoring for real")

**Interfaces — produces:** `./restore.sh <file> [--yes]`. Exit 0 only when the app runs on the restored database.

- [ ] **Step 1: Write it**, in this order: read `.env`; check the file; say which file, its date and size, and that newer records are lost; read the word `restore` unless `--yes`; start `db` and wait; restore into a new database `carepath_restore` with `--exit-on-error`, and count the clinics; only then stop `backend` and `web`, drop `carepath`, rename, set the two database-level grants again, start everything and wait until healthy. A trap drops `carepath_restore` and starts the app again if anything failed.
- [ ] **Step 2: Prove it on the local setup** (`docker-compose.local.yml`), with one clinic made after the backup:
  - the clinic is gone afterwards and the old sign-in works;
  - a wrong `BACKUP_PASSPHRASE`, a file cut in half, and any word but `restore`: exit not 0, the newer clinic is still there, the app answers.
- [ ] **Step 3: README.** The typed commands are replaced by the script, for a damaged server and for a new one.
- [ ] **Step 4: Commit** `feat(deploy): restore a backup with one command`

### Task 9: The release check

**Files:**
- Create: `deploy/check/release-check.sh`, `docker-compose.check.yml`, `journey.py`, `zap.yaml`, `zap-accepted.json`, `README.md`
- Create: `.github/workflows/release-check.yml`

**Interfaces — produces:**
- `release-check.sh [--no-attack]`; exit 0 only if every part passed; a summary at the end
- `journey.py run --base URL --contract FILE --out state.json [--proxy URL]` and `journey.py verify --base URL --state state.json`

- [ ] **Step 1: The guard.** It stops before doing anything if `deploy/server/.env` or `deploy/server/backups` exists, or a Compose project named `carepath` runs. It makes its own `.env`, uses `COMPOSE_PROJECT_NAME=carepath-check`, and removes on exit only what it made. Try all three stops.
- [ ] **Step 2: `journey.py run`** goes through the product by the API: operator, clinic, four roles, a verified doctor, patients with and without an ID, visits, a dispute, the portal. It prints every line of `contract.txt` it didn't call. The check setup turns request limits off and makes tokens last two hours.
- [ ] **Step 3: The round trip.** `backup.sh`; `down -v`; start `db` alone; `restore.sh --yes`; `journey.py verify` signs in with the old passwords and reads the same visit, dispute and patient back. Show it can fail: change the diagnosis in `state.json`.
- [ ] **Step 4: The attack.** The journey runs through ZAP as a proxy, then ZAP visits the pages and attacks what it saw, each request with the token it was made with. Not attacked, and printed: sign-out, password change, remove, revoke, cancel, suspend, reject, withdraw, unlink. At most 20 minutes. A finding of medium risk or higher that isn't in `zap-accepted.json` (rule, address, reason) fails the check. Show it can fail: remove the CSP header from the web image.
- [ ] **Step 5: Run it whole, here.** Fix what it finds, test first.
- [ ] **Step 6: The workflow.** `workflow_dispatch` runs all of it and keeps ZAP's report as an artifact for 30 days. `pull_request` with paths `deploy/**`, `src/main/resources/db/migration/**` and the workflow itself runs `--no-attack`. `permissions: contents: read`, `timeout-minutes: 45`, no secrets.
- [ ] **Step 7: Commit** `feat(deploy): a release check of the real setup`

### Task 10: Documents and the second pull request

- [ ] **Step 1: `docs/security/release-check.md`:** the date, what ran, each finding and what was done.
- [ ] **Step 2: Close the lists.** `PORT-CHECKLIST.md` SEC-R5, R6, R7, R8, R11, R14, R15: the test that proves each, or why it was dropped. `A0-CARRIES.md`: the A10 and A11 rows (the Redis address note goes in `application.yml` beside `REDIS_PASSWORD`). `docs/LATER.md`: the proxy and purge rows go; alerts stay. Roadmap: A11 done.
- [ ] **Step 3: `deploy/server/README.md`, "Before each release":** press "Release check" and wait for green; take a backup; tell clinics what changes; update; look at the sign-in page and the logs. `CLAUDE.md`: one line, a new endpoint also needs a row in `EndpointRules`.
- [ ] **Step 4: Full suites**, backend and frontend. Expected: all pass.
- [ ] **Step 5: Fresh reviewer** over the whole range, with Review Focus 2 to 5. Critical and Important fixed test first, then the full suite.
- [ ] **Step 6: Push and open a draft pull request**, with "Fresh review" listing every finding.
