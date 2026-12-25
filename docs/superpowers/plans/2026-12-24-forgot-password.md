# Forgot password, by email: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Staff confirm their email once, and can then reset a forgotten password with a link sent to it.

**Architecture:** A small mail port with a Resend version and a logging one. A signed-in person confirms their address with a code. The public "forgot" endpoint answers at once and does its work on a small background pool. Reset links live in their own table, tied to the password version, so they never touch an administrator's link.

**Tech Stack:** Java 21 (`java.net.http`), Spring Boot 3.5, Postgres 16, Redis; React 18 + TypeScript + Vitest. No new dependency.

**Spec:** `docs/superpowers/specs/2026-12-24-forgot-password-design.md`

## Global Constraints

- Every endpoint is named in `AuthorizationCoverageTest`. The code endpoints also go in `PendingClinicSetup`: the lone administrator of a new clinic needs them most.
- Request bodies are DTOs with `@Valid`: email `@NotBlank @Email @Size(max = 255)`, code `@Pattern("\\d{6}")`, token `@NotBlank @Size(max = 200)`, password `@Size(min = 8, max = 72) @BcryptPassword`. `toString` of each is redacted.
- Codes, links and addresses are never logged; logs name a login by number.
- Settings: `carepath.mail.resend-api-key: ${RESEND_API_KEY:}`, `carepath.mail.from: ${MAIL_FROM:}`, `carepath.mail.timeout: ${MAIL_TIMEOUT:5s}`, `carepath.security.password-reset-ttl: ${PASSWORD_RESET_TTL:PT1H}`, `carepath.security.email-code-ttl: ${EMAIL_CODE_TTL:PT15M}`.
- Buckets, all `FailMode.CLOSED`: `forgot-password-ip` 10/10m, `forgot-password-account` 3/1h (`KeyKind.STAFF_ACCOUNT`), `reset-password-ip` 10/10m, `staff-email-code` 3/1h per login.
- One migration, `V18__staff_email_reset.sql`, with the conditional `carepath_app` grants (no DELETE).
- Screen copy word for word from the spec, `ar` and `en`. CSP `'self'` only.
- The contract file is generated: `mvn -q -Dtest=ApiContractTest -Dcontract.update=true test`.
- Test first. Commit trailers as in the branch's last commit. No model names in commits, code or the PR. Nothing is pushed before Task 6.

One integration test runs with: `mvn -q -B -Dit.test=X -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`

## Review Focus

1. **The mail service is slow, down, or over its daily quota:** nobody's sign-in slows down, a code says it wasn't sent, and "forgot" still gives its one answer. Tests in Tasks 1, 2 and 3.
2. **A stranger who knows a colleague's email keeps asking:** at most 3 emails an hour, and neither an administrator's link nor an earlier reset link stops working. Test in Task 3.
3. **A mistyped address:** whoever receives the code can do nothing with it, and no reset link ever goes there. Tests in Tasks 2 and 3.
4. **A person removed, or a clinic suspended, between asking and using the link:** a removed person's link is refused; at a suspended clinic, no link goes out. Test in Task 3.
5. **The link opened where a colleague is signed in:** the page warns first, and afterwards the colleague is signed out, so nobody works under the wrong name. Test in Task 5.

---

### Task 1: Sending an email

**Files:**
- Create: `mail/MailSender.java`, `mail/Mail.java`, `mail/MailNotSentException.java`, `mail/ResendMailSender.java`, `mail/LoggingMailSender.java`, `mail/StaffMails.java`, `config/MailConfig.java`, `config/MailProperties.java`
- Modify: `application.yml`, `deploy/server/docker-compose.yml`, `deploy/server/.env.example`
- Test: `mail/ResendMailSenderTest.java`, `mail/StaffMailsTest.java`, `config/MailConfigTest.java`

**Interfaces:**
- Produces:
  - `interface MailSender { boolean enabled(); void send(String to, Mail mail) throws MailNotSentException; }` (`MailNotSentException` is unchecked; its message holds a reason such as `http-429`, never an address)
  - `record Mail(String subject, String text, String html)`, `toString` redacted
  - `StaffMails.code(String clinicName, String code): Mail`, `StaffMails.resetLink(String clinicName, String url): Mail`

- [ ] **Step 1: Write the failing tests:**
  - `ResendMailSenderTest`, against a local `HttpServer`: posts to `/emails` with `Authorization: Bearer <key>` and `from`, `to`, `subject`, `text`, `html`; 200 passes; 401, 429, 500, a dropped connection and an answer slower than the timeout each throw `MailNotSentException` whose message holds neither the key nor the address.
  - `StaffMailsTest`: both languages, Arabic first with `dir="rtl"`; the code or link once per language; a clinic named `<b>A&B</b>` is escaped in the HTML; the subject never holds the clinic's name.
  - `MailConfigTest`: no key gives `LoggingMailSender` with `enabled()` false; key and sender give `ResendMailSender`; a key without a sender refuses to start and names `MAIL_FROM`.
- [ ] **Step 2: Run** `mvn -q -B -Dtest='ResendMailSenderTest,StaffMailsTest,MailConfigTest' test`. Expected: FAIL to compile.
- [ ] **Step 3: Implement**, following `SiteverifyTurnstileVerifier` (its `HttpClient`, proxy and timeout). No redirects, no retry. The address is `carepath.mail.resend-url`, `https://api.resend.com/emails` by default. `docker-compose.yml` passes `RESEND_API_KEY`, `MAIL_FROM`, and also `INVITE_TTL`, `PASSWORD_LINK_TTL` and `PASSWORD_RESET_TTL` with their defaults: the first two had no effect on the server until now.
- [ ] **Step 4: Run** the three tests, then `docker compose -f deploy/server/docker-compose.yml config -q` with a filled `.env` copy in the scratchpad. Expected: exit 0.
- [ ] **Step 5: Commit** `feat(mail): send email through Resend, or only log when it isn't set up`

### Task 2: Confirming an email with a code (API)

**Files:**
- Create: `src/main/resources/db/migration/V18__staff_email_reset.sql`, `domain/EmailCode.java`, `repository/EmailCodeRepository.java`, `service/EmailConfirmationService.java`, `web/dto/ConfirmEmailRequest.java`
- Modify: `domain/AppUser.java`, `web/MyAccountController.java`, `service/MyAccountService.java`, `web/dto/MyProfileResponse.java`, `security/PendingClinicSetup.java`, `security/CarePathSecurityProperties.java`, `service/DomainError.java`, `application.yml`, `docs/api/contract.txt` (generated)
- Test: `migration/V18StaffEmailResetIT.java`, `web/EmailConfirmationIT.java`, `security/AuthorizationCoverageTest.java`, `security/PendingClinicSetupTest.java`

**Interfaces:**
- Consumes: `MailSender`, `StaffMails.code`
- Produces:
  - `app_user.email_confirmed_at TIMESTAMPTZ`
  - `email_code(user_id BIGINT PRIMARY KEY REFERENCES app_user (id), code_hash VARCHAR(72) NOT NULL, expires_at TIMESTAMPTZ NOT NULL, tries INTEGER NOT NULL DEFAULT 0)`
  - `password_reset_link(id BIGSERIAL PRIMARY KEY, facility_id BIGINT NOT NULL REFERENCES facility (id), user_id BIGINT NOT NULL REFERENCES app_user (id), token_hash VARCHAR(64) NOT NULL UNIQUE, credential_version INTEGER NOT NULL, expires_at TIMESTAMPTZ NOT NULL, used_at TIMESTAMPTZ, created_at TIMESTAMPTZ NOT NULL DEFAULT now())`, used by Task 3
  - `POST /api/v1/me/email-code` → 204; 429 `RATE_LIMITED`; 503 `EMAIL_NOT_SENT`
  - `POST /api/v1/me/email-code/confirm` `{code}` → 204; 400 `EMAIL_CODE_WRONG`
  - `MyProfileResponse` gains `Boolean emailConfirmed`, left out when email is off
  - `AppUser.isEmailConfirmed(): boolean`, `AppUser.confirmEmail(OffsetDateTime now): void`

- [ ] **Step 1: Write the failing tests.** `EmailConfirmationIT` uses a recording `MailSender`:
  - `theCodeInTheEmail_confirms`: the mail goes to the login's own address, the profile turns from `false` to `true`, and the stored hash isn't the code.
  - `aWrongCode_isRefused_andTheFifthKillsTheRightOne`: five wrong ones, then the right one: 400 every time. Two wrong ones sent at once count as two.
  - `anExpiredCode_isRefused`, `aNewCode_replacesTheOld`.
  - `anotherLoginsCode_confirmsNothing` (Review Focus 3): a colleague's code sent by me is 400, and neither of us is confirmed.
  - `theFourthCodeInAnHour_is429`; `whenTheMailFails_itSaysSo` gives 503 and the profile stays `false`; `whenMailIsOff_theProfileLeavesItOut`.
  - `aPendingClinicsAdmin_canConfirm`.
  - `V18StaffEmailResetIT`: from V17 with a login, nobody is confirmed.
- [ ] **Step 2: Run** `-Dit.test='EmailConfirmationIT,V18*'`. Expected: FAIL to compile.
- [ ] **Step 3: Implement.** The code comes from `SecureRandom`, stored with `PasswordEncoder`. The row is saved and committed first, and the mail goes out with no transaction open. Checking locks the login (`lockById`), and a wrong try is committed even though the answer is 400 (`noRollbackFor = DomainException.class`).
- [ ] **Step 4: Run** `mvn -q -B test` and `-Dit.test='EmailConfirmationIT,V18*,AppRoleGrantsIT,MyAccountIT'`. Expected: exit 0.
- [ ] **Step 5: Prove the tests bite.** In a scratch copy: letting the 400 roll back the count fails the five-tries test.
- [ ] **Step 6: Commit** `feat(staff): confirm an email with a code`

### Task 3: Forgot and reset (API)

**Files:**
- Create: `domain/PasswordResetLink.java`, `repository/PasswordResetLinkRepository.java`, `service/PasswordResetService.java`, `config/MailExecutorConfig.java`, `web/dto/ForgotPasswordRequest.java`, `web/dto/ResetPasswordRequest.java`, `web/dto/AuthOptionsResponse.java`
- Modify: `web/AuthController.java`, `security/SecurityConfig.java`, `security/RateLimitPolicy.java`, `security/TurnstileFilter.java`, `security/CarePathSecurityProperties.java`, `service/DomainError.java`, `docs/api/contract.txt` (generated)
- Test: `web/PasswordResetIT.java`, `security/AuthorizationCoverageTest.java`, `security/DenyByDefaultSecurityTest.java`, `security/RateLimitFilterTest.java`, `security/TurnstileFilterTest.java`

**Interfaces:**
- Consumes: `MailSender`, `StaffMails.resetLink`, `AppUser.isEmailConfirmed`, table `password_reset_link`
- Produces:
  - `GET /api/v1/auth/options` → `{"password_reset": boolean}` (`MailSender.enabled()`)
  - `POST /api/v1/auth/forgot-password` `{facility_id, email}` → 202, empty body; Turnstile action `staff-forgot`
  - `POST /api/v1/auth/reset-password` `{token, password}` → 204, no cookie; 400 `RESET_LINK_INVALID`; Turnstile action `staff-reset`
  - Link: `{APP_BASE_URL}/reset-password#token=…`

- [ ] **Step 1: Write the failing tests** (`PasswordResetIT`, with a recording `MailSender`):
  - `aConfirmedPerson_getsALink_andItSetsThePassword`: old password refused, new one signs in, an older session gets 401, `password_link_by` stays null, a locked login is unlocked.
  - `everyoneElse_getsTheSameAnswer_andNoMail`: an unknown email, an unconfirmed one (Review Focus 3), a removed person, a person with no active role, the same email at another clinic, a suspended clinic, a clinic that doesn't exist. Same status, body and headers.
  - `theAnswerDoesNotWaitForTheMail` (Review Focus 1): a sender that blocks; the answer comes first. When it throws, the answer is the same and the log holds no address.
  - `askingAgain_killsNoLink` (Review Focus 2): the first reset link and an administrator's link still work after two more requests; the fourth in an hour is 429, for an unknown email too.
  - `aLinkWorksOnce`: used twice in a row and twice at once, one wins. After it, the second reset link and the administrator's link are refused.
  - `anyNewPassword_endsTheLink`: changed on My account, then the link is 400.
  - `aRemovedPersonsLink_isRefused` (Review Focus 4); `anExpiredLink_isRefused`; `aPendingClinicsAdmin_canReset`.
- [ ] **Step 2: Run** `-Dit.test=PasswordResetIT`. Expected: FAIL to compile.
- [ ] **Step 3: Implement.** The controller hands `facility_id` and the email to a pool of 2 threads with a queue of 100; a full queue drops the request and logs a warning. The job binds `TenantScope`, checks SER-4 with the same `FacilityAdmission` as sign-in, saves the link, and mails after the commit. Reset locks the login, then claims the link with one conditional UPDATE (unused, not expired, same `credential_version`), then `setPassword(hash, now, null)`, `endAll`, `invites.supersede`, `loginAttempts.recordSuccess`, `evictStaffAfterCommit`.
- [ ] **Step 4: Run** `mvn -q -B test` and `-Dit.test='PasswordResetIT,PasswordLinkIT,InviteIT,AuthIT,RateLimit*IT,Turnstile*IT,AppRoleGrantsIT'`. Expected: exit 0.
- [ ] **Step 5: Prove the tests bite.** In a scratch copy: dropping the confirmed check, and dropping the `credential_version` comparison, each fails a test.
- [ ] **Step 6: Commit** `feat(auth): staff reset a forgotten password by email`

### Task 4: Confirming, on screen

**Files:**
- Create: `frontend/src/screens/staff/ConfirmEmail.tsx`
- Modify: `frontend/src/api/myAccount.ts`, `frontend/src/state/staffSession.tsx`, `frontend/src/screens/staff/StaffLayout.tsx`, `MyAccount.tsx`, `frontend/src/i18n/messages.ts`, `frontend/src/styles/admin.css`
- Test: `frontend/src/screens/staff/confirm-email.test.tsx`

**Interfaces:**
- Consumes: `email_confirmed`, the two code endpoints
- Produces: `StaffSessionValue.emailToConfirm: boolean`, `.emailConfirmed(): void`; `myAccountApi.sendEmailCode(): Promise<void>`, `.confirmEmail(code: string): Promise<void>`

- [ ] **Step 1: Write the failing tests:** the strip shows only for `email_confirmed: false`, not when it is left out or can't be read; its link opens My account; send, type, confirm, and both the strip and the panel go; Arabic digits and spaces are taken (`٤٥ ٦١٢٣`); wrong code, not sent, and too many each say their own words and keep the box; the status line is in the page from the start; a double tap sends one code; Arabic words.
- [ ] **Step 2: Run** `npx vitest run src/screens/staff/confirm-email.test.tsx`. Expected: FAIL.
- [ ] **Step 3: Implement.** The profile is read once after sign-in or a reload. The code box is `inputMode="numeric"`, `autoComplete="one-time-code"`, `dir="ltr"`.
- [ ] **Step 4: Run** the file, then `npm test` and `npm run typecheck`. Expected: pass.
- [ ] **Step 5: Commit** `feat(staff): confirm your email on My account`

### Task 5: Forgot and reset, on screen

**Files:**
- Create: `frontend/src/screens/staff/ForgotPassword.tsx`, `frontend/src/screens/staff/ClinicPicker.tsx` (moved out of `StaffLogin.tsx`, unchanged)
- Modify: `frontend/src/screens/staff/StaffLogin.tsx`, `AcceptInvite.tsx`, `frontend/src/api/staff.ts`, `frontend/src/lib/turnstile.ts`, `frontend/src/App.tsx`, `frontend/src/i18n/messages.ts`
- Test: `frontend/src/screens/staff/forgot-password.test.tsx`, `staff-login.test.tsx`, `accept-invite.test.tsx`

**Interfaces:**
- Consumes: the three endpoints of Task 3
- Produces: routes `/staff/forgot-password` and `/reset-password`; `AcceptInvite` takes `purpose="reset"`; `forgotPassword(facilityId: number, email: string, turnstileToken?: string)`, `resetPassword(token: string, password: string, turnstileToken?: string)`

- [ ] **Step 1: Write the failing tests:** the sign-in page shows the link when `password_reset` is true, and today's sentence when it is false or can't be read; the clinic picked there and the email typed there are filled in on the next page; the one answer shows after 202; 429, no network and a failed robot check say their words and keep the form; the reset page empties the address, warns when a colleague is signed in and signs them out after (Review Focus 5); a dead link leads to `/staff/forgot-password`; Arabic words.
- [ ] **Step 2: Run** the three files. Expected: FAIL.
- [ ] **Step 3: Implement.** The clinic and email travel in the router's state, never in the address. `resetPassword` calls `/auth/logout` after it, as `acceptInvite` does.
- [ ] **Step 4: Run** `npm test`, `npm run typecheck`, `npm run build:live`, `npm run check:no-mock`. Expected: pass.
- [ ] **Step 5: Commit** `feat(staff): forgot your password, by email`

### Task 6: Documents, the whole check, the pull request

- [ ] **Step 1: Documents.** `deploy/server/README.md`: opening the account, the DNS records, the two settings, tracking off, and how to test with your own login. `README.md`, `frontend/README.md`, `docs/LATER.md` (the email row and the lone-administrator point), `docs/port/PORT-CHECKLIST.md` (AUTH-R16 to R18 for staff), the roadmap (new D26; D15 closed for staff). Commit.
- [ ] **Step 2: Full suites**, backend and frontend, and the live build. Expected: all pass.
- [ ] **Step 3: A real browser**, `ar` and `en`, 390 and 1280 px, with a local stand-in for Resend: confirm, sign out, forget, reset, sign in; a wrong code; a used link; email switched off; the stand-in stopped. No CSP message, no sideways scroll.
- [ ] **Step 4: Fresh reviewer** on the whole range with this plan's Review Focus. Critical and Important findings test-first, then the full suites again.
- [ ] **Step 5: Push once, open a draft pull request** with the findings and why the contract file changed. Report to the owner. It stays a draft until they ask.
