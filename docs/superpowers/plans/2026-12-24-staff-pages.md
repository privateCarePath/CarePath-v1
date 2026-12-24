# Staff pages and password links: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Administrators manage one staff member and hand over password links, former staff come back with the same email, and everyone sees their account and changes their own password.

**Architecture:** Every staff password set raises a version on the login. Access and refresh tokens carry it, so older sessions end, as patients' sessions already do. A password link is an invite row with another purpose, accepted at the same public address. "Invite again" reopens the same login. Three pages use this in the clinic shell.

**Tech Stack:** Java 21, Spring Boot 3.5, Postgres 16, Redis; React 18 + TypeScript + Vitest. Nothing new.

**Spec:** `docs/superpowers/specs/2026-12-24-staff-pages-design.md` (approved by the owner on 2026-12-24)

## Global Constraints

- Every endpoint is named in `AuthorizationCoverageTest`. Another clinic's person answers the same 404 `STAFF_ROLE_NOT_FOUND` as one nobody has.
- Only `GET /api/v1/me/profile` and `POST /api/v1/auth/change-password` are added to `PendingClinicSetup`.
- Request bodies are DTOs with `@Valid`. New passwords: `@Size(min = 8, max = 72) @BcryptPassword`; the current one `@Size(max = 200)`. `toString` of anything with a link, password, name or email is redacted.
- A link or password is never logged. Only the link's SHA-256 is stored. Answers with a link or a token are `Cache-Control: no-store`.
- Password link: once, 24 hours, `carepath.security.password-link-ttl: ${PASSWORD_LINK_TTL:PT24H}`. Invites stay at 72.
- Own password: 5 tries in 10 minutes per login, bucket `staff-password-change`, `FailMode.CLOSED`.
- One new migration, `V17__staff_passwords.sql`. No new table, so no new grants. Merged migrations are not edited.
- Screen copy word for word from the spec, in `ar` and `en`. CSP `'self'` only.
- The contract file is generated: `mvn -q -Dtest=ApiContractTest -Dcontract.update=true test`.
- Commit trailer lines as in the branch's last commit. No model names in commits, code or the PR. Nothing is pushed before Task 7.

One integration test runs with: `mvn -q -B -Dit.test=X -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`

## Review Focus

1. **A session being renewed, or a sign-in with the old password, at the moment the password changes:** neither gives a session that outlives the change. Tests in Tasks 1 and 4.
2. **A person with several roles, one of them taken away, or taken away and given again:** the page, the Former tab and the link go by what they hold now, and nobody is in two tabs. Tests in Tasks 2 and 3.
3. **A shared clinic email such as `reception@`, typed for a new person:** old visits and log lines never change name. Test in Task 3.
4. **The access token runs out while someone types their new password:** the change goes through after one renewal, without hanging and without using two tries. Test in Task 6.
5. **A link opened twice, or in a browser where someone else is signed in:** the first use wins, the second says the link no longer works, and that other person's name never shows on what follows. Tests in Tasks 2 and 5.

---

### Task 1: Staff sessions end when the password changes

**Files:**
- Create: `src/main/resources/db/migration/V17__staff_passwords.sql`; test `migration/V17StaffPasswordsIT.java`
- Modify: `domain/AppUser.java`, `domain/RefreshToken.java`, `domain/InviteToken.java`, `security/AuthenticatedUser.java`, `security/JwtService.java`, `security/SessionRevalidator.java`, `cache/SessionStateCache.java`, `service/AuthService.java`, `service/RefreshTokenService.java`, `repository/AppUserRepository.java`
- Test: `security/JwtServiceTest.java`, `web/SessionRevalidationIT.java`, `service/RefreshTokenReuseIT.java`, `web/InviteIT.java`; the other callers of `issueStaff` and `new AuthenticatedUser` only gain an argument

**Interfaces:**
- Produces:
  - Columns: `app_user.credential_version INTEGER NOT NULL DEFAULT 0`, `app_user.password_changed_at TIMESTAMPTZ`, `app_user.password_link_by BIGINT REFERENCES app_user (id)`; `refresh_token.credential_version INTEGER NOT NULL DEFAULT 0`; `invite_token.purpose VARCHAR(10) NOT NULL DEFAULT 'INVITE' CHECK (purpose IN ('INVITE', 'PASSWORD'))`, `invite_token.issued_by BIGINT REFERENCES app_user (id)`; index `ix_visit_doctor ON visit (doctor_id, visit_datetime DESC) WHERE amends_visit_id IS NULL`
  - `AppUser.setPassword(String hash, OffsetDateTime now, Long linkBy): void`, the only way to set a hash: raises the version, sets the time and `password_link_by`. `setPasswordHash` goes.
  - `AppUserRepository.lockById(Long id): Optional<AppUser>` (`PESSIMISTIC_WRITE`)
  - `AuthenticatedUser(Long userId, Long facilityId, Long personId, Set<StaffType> staffTypes, int credentialVersion)`
  - `JwtService.issueStaff(long userId, long facilityId, long personId, Set<StaffType> staffTypes, int credentialVersion): String`
  - `RefreshTokenService.issueForStaff(long userId, long facilityId, int credentialVersion): String`, `.endAll(long userId, String reason): void`

- [ ] **Step 1: Write the failing tests:**
  - `V17StaffPasswordsIT`: on a database at V16 with a login, a refresh token and an open invite, V17 gives versions 0, no date, purpose `INVITE` and no issuer; a purpose of `OTHER` is refused.
  - `JwtServiceTest.staffToken_carriesTheCredentialVersion`; `staffTokenWithoutACredentialVersion_isInvalid`.
  - `SessionRevalidationIT.anOlderPasswordsToken_isRefusedOnTheNextRequest`: 200; then the version goes up through an accepted link; then 401 `SESSION_REVOKED`, also with the state already cached.
  - `RefreshTokenReuseIT.aRefreshTokenFromBeforeThePassword_isRefused_andEndsNothingElse`: a token with version 0 while the login is at 1: 401 `INVALID_REFRESH_TOKEN`; the token with version 1 still renews.
  - `RefreshTokenReuseIT.aRenewalThatStartedBeforeTheChange_givesNoLastingSession` (Review Focus 1): a refresh row with the old version, inserted after `endAll`, can't be renewed.
  - `InviteIT.acceptingAnInvite_datesThePassword`: version 1, a date, no `password_link_by`.
- [ ] **Step 2: Run** them. Expected: FAIL to compile, then on the missing columns.
- [ ] **Step 3: Implement.** `login` and `refresh` put the version of the login row they read into both tokens. `refresh` compares the stored token's version with the login's and answers `InvalidRefreshTokenException`, without ending the family. `acceptInvite` takes the login with `lockById`, calls `setPassword`, then `endAll`. The cached staff state becomes `ACTIVE:<version>:<types>`, and `staffKey` uses `staff2:`, so an entry written by the version before is never read.
- [ ] **Step 4: Run** `mvn -q -B test` and `-Dit.test='V17*,AppRoleGrantsIT,Session*IT,RefreshToken*IT,RefreshCookieIT,InviteIT,AuthIT,Jwt*IT,ContainerErrorShapeIT'`. Expected: exit 0.
- [ ] **Step 5: Prove the tests bite.** In a scratch copy: dropping the comparison in `refresh` fails two tests; dropping the version from `SessionRevalidator` fails one.
- [ ] **Step 6: Commit** `feat(auth): setting a password ends a staff member's other sessions`

### Task 2: One staff member, and their password link (API)

**Files:**
- Create: `service/StaffMemberService.java`, `web/dto/StaffMemberResponse.java`; test `web/StaffMemberIT.java`, `web/PasswordLinkIT.java`
- Delete: `web/StaffProfileController.java`, `service/StaffProfileService.java`, `web/dto/StaffProfileResponse.java`, `ClinicStaffIT.staffProfile_isReadableByAnyStaffTypeInTheClinic`
- Modify: `web/ClinicStaffController.java`, `service/InviteService.java`, `service/AuthService.java`, `service/EmailNotifier.java` and its stub, `service/DomainError.java`, `repository/InviteTokenRepository.java`, `repository/VisitRepository.java`, `security/CarePathSecurityProperties.java`, `application.yml`, `docs/api/contract.txt` (generated)
- Test: `security/AuthorizationCoverageTest.java`, `security/DenyByDefaultSecurityTest.java`, `service/InviteServiceTest.java`

**Interfaces:**
- Consumes: Task 1.
- Produces:
  - `GET /api/v1/clinic/staff/people/{personId}` → `StaffMemberResponse(long personId, String fullName, String email, boolean self, List<Role> roles, long visitsRecorded, OffsetDateTime lastVisitAt)` with `Role(StaffType staffType, String specialty, OffsetDateTime joinedAt)`; `lastVisitAt` left out when null
  - `POST /api/v1/clinic/staff/people/{personId}/password-link` → 201 `InviteLinkResponse`, which exists (`invite_url`, `expires_at`); the address in it is `{base-url}/new-password#token=…`
  - `InviteService.issue(long facilityId, long userId, Long issuedBy): IssuedInvite`, `.issuePasswordLink(long facilityId, long userId, long issuedBy): IssuedInvite`. The operator's two calls pass `null`.
  - `DomainError.OWN_PASSWORD_LINK` (409)

- [ ] **Step 1: Write the failing tests** in `StaffMemberIT`:
  - `anAdministratorSeesThePerson`: administrator and doctor, one page with both roles in the order ADMIN, DOCTOR, NURSE, RECEPTIONIST; no national ID, password or user id in the body.
  - `visits_countOnlyWhatTheyRecorded`: two visits, one of them corrected by a colleague and one by themselves, one withdrawn with its correction, one by a colleague: 2, and the date of the later one. Another clinic's visit isn't counted.
  - `self_isTrueOnlyOnYourOwnPage`.
  - `noActiveRole_is404`: removed, only invited, another clinic's, unknown: the same body apart from its timestamp (Review Focus 2). With one of two roles taken away: 200 with the other.
  - `onlyAnAdministrator`: doctor, nurse, receptionist, patient, platform 403; none 401; clinic in review 403 `FACILITY_NOT_VERIFIED`.
- [ ] **Step 2: Write the failing tests** in `PasswordLinkIT`:
  - `forgottenPassword_theWholePath`: a link; the old password still signs in; the link sets a new one; the old password 401, the new one 200; the old access token and refresh cookie 401; no role added or lost; `password_link_by` is the administrator.
  - `theLink_worksOnce_forADay`: second use, used late (`expires_at` moved), replaced by a newer one, after removal, and after their last role was revoked: all 400 `INVITE_INVALID` with one body (Review Focus 5). `expires_at` is 24 hours away.
  - `usingIt_clearsASignInLock`: five wrong tries lock; after the link, the new password signs in at once.
  - `notForYourself` 409 `OWN_PASSWORD_LINK`; `forAnotherAdministrator` 201; `noActiveRole_is404`; roles and clinics as in Step 1.
  - `isNeverLogged_andNoStore` (as `InviteIT.inviteUrl_isFragmentOnly_andNeverLogged`), URL pattern `^https://app\.carepath\.test/new-password#token=[A-Za-z0-9_-]{43}$`.
  - `verifyingAClinic_doesNotExtendIt`, against `extendOpen`.
  - `anInviteLink_stillJoins`: the invite tests of `InviteIT` stay as they are.
- [ ] **Step 3: Run.** Expected: FAIL, 404 from the missing addresses.
- [ ] **Step 4: Implement.** `acceptInvite` branches on the row's purpose: `PASSWORD` needs an active login and activates nothing; `INVITE` is as today. `password_link_by` is the row's `issued_by` for `PASSWORD`, and for an `INVITE` of a login that already had a password; otherwise empty. The lock is cleared after commit. The count is one query: `doctor_id = :user AND amends_visit_id IS NULL AND NOT EXISTS (voided_visit)`, with `max(visit_datetime)`.
- [ ] **Step 5: Run** both classes, `InviteIT`, `ClinicStaffIT`, `PendingClinicGateIT`, `PlatformFacility*IT`, and `mvn -q -B test`. Expected: exit 0 except `ApiContractTest`.
- [ ] **Step 6: Prove the tests bite.** Without the clinic in the person's query, the 404 test fails; without the purpose in `extendOpen`, its test fails.
- [ ] **Step 7: Regenerate the contract.** Expected diff: one address gone with its type, two added, one new type, one code.
- [ ] **Step 8: Commit** `feat(staff): an administrator opens a staff member and gives a password link (API)`

### Task 3: Coming back with the same email (API)

**Files:**
- Create: `web/dto/FormerStaffEntry.java`, `web/dto/InviteAgainRequest.java`; test `web/FormerStaffIT.java`
- Modify: `service/UserService.java`, `service/ClinicStaffService.java`, `web/ClinicStaffController.java`, `repository/AppUserRepository.java`, `repository/StaffRoleRepository.java`, `service/DomainError.java`, `docs/api/contract.txt` (generated); `architecture/StaffRoleRepositoryScopeTest.java` must stay green as it is
- Test: `web/InviteIT.java`, `security/AuthorizationCoverageTest.java`

**Interfaces:**
- Consumes: `InviteService.issue(long, long, Long)`; `FacilityRepository.lockById`.
- Produces:
  - `GET /api/v1/clinic/staff/former` → `List<FormerStaffEntry(long personId, String fullName, String email, List<StaffType> roles)>`, by name; logins with a password, no `ACTIVE` or `PENDING` role here. `roles` are the ones taken away, once each; cancelled invites (`rejected_reason = 'invite cancelled'`) don't count.
  - `POST /api/v1/clinic/staff/people/{personId}/invite` with `InviteAgainRequest(List<StaffType> staffTypes, String specialty)`, the same rules as `InviteRequest` → 201 `InviteResponse`
  - `DomainError.FORMER_STAFF_EMAIL`, `.STAFF_STILL_HERE` (both 409)

- [ ] **Step 1: Write the failing tests** in `FormerStaffIT`:
  - `aRemovedPerson_isFormer_andComesBack`: removed doctor; in the list with DOCTOR; invited again as ADMIN and DOCTOR; now under invites and not in the list; the old password 401; after the link the new one signs in with exactly those two roles, the same person and login; their visits still count; `password_link_by` is the administrator.
  - `cancellingAnInviteAgain_putsThemBack`: in the list again, still with DOCTOR only; the old password still 401.
  - `whoIsNotFormer`: active, invited, a never accepted cancelled invite, someone with one of two roles left, another clinic's person (Review Focus 2).
  - `inviteAgain_refusals`: active or invited `STAFF_STILL_HERE`; a never accepted cancelled invite, another clinic's and unknown person the same 404; a doctor without a specialty `DOCTOR_SPECIALTY_REQUIRED`; no role, a role twice `VALIDATION_ERROR`; every other role 403.
  - `twoAdministratorsAtOnce_oneInvite`: one 201 and one 409, one open link.
- [ ] **Step 2: Write the failing tests** in `InviteIT`:
  - `aCancelledInvite_canBeSentAgain_withTheSameEmail`: another name, another role; the first link `INVITE_INVALID`; the new one joins under the new name with only the new role.
  - `aFormerMembersEmail_isRefused_andNothingIsRenamed` (Review Focus 3): 409 `FORMER_STAFF_EMAIL`, also in capitals; the body names nobody; the login's and person's names are unchanged.
  - `anActiveOrInvitedEmail_isStillTaken`: `EMAIL_TAKEN`.
- [ ] **Step 3: Run.** Expected: FAIL.
- [ ] **Step 4: Implement.** `invite` and "invite again" lock the clinic's row first, as `removePerson` does. "Invite again" sets `active = false`, keeps the hash and the name, sets the specialty and saves one `PENDING` role for each choice. `invite` for a login without a password and without `ACTIVE` or `PENDING` roles renames login and person and does the same. The creation of the `PENDING` roles is one private method for all three.
- [ ] **Step 5: Run** `FormerStaffIT`, `InviteIT`, `ClinicStaff*IT`, `PendingClinic*IT`, `PlatformFacility*IT`, `mvn -q -B test`. Expected: exit 0 except `ApiContractTest`; regenerate it: two addresses, their types, two codes.
- [ ] **Step 6: Commit** `feat(staff): invite former staff again with the same email (API)`

### Task 4: My account (API)

**Files:**
- Create: `web/MyAccountController.java`, `service/MyAccountService.java`, `web/dto/MyProfileResponse.java`, `web/dto/ChangePasswordRequest.java`; test `web/MyAccountIT.java`
- Modify: `web/AuthController.java`, `security/PendingClinicSetup.java`, `security/CarePathSecurityProperties.java`, `security/RateLimitPolicy.java` (its table only), `service/DomainError.java`, `docs/api/contract.txt` (generated)
- Test: `security/AuthorizationCoverageTest.java`, `security/PendingClinicSetupTest.java`, `web/PendingClinicGateIT.java`

**Interfaces:**
- Consumes: Task 1; `RateLimitConfig.limiter`; `StaffMemberResponse.Role`.
- Produces:
  - `GET /api/v1/me/profile` → `MyProfileResponse(String fullName, String email, String clinicName, List<StaffMemberResponse.Role> roles, OffsetDateTime passwordChangedAt, String passwordLinkBy)`; the last two left out when null; `passwordLinkBy` is a name
  - `POST /api/v1/auth/change-password` with `ChangePasswordRequest(String currentPassword, String newPassword)` → `TokenPairResponse` and a new refresh cookie
  - `DomainError.CURRENT_PASSWORD_WRONG` (400), `DomainError.SESSION_REVOKED` (401, the code and message `SessionRevalidationFilter` already answers with)
  - both `hasAnyRole('ADMIN','DOCTOR','NURSE','RECEPTIONIST')`; the login comes from the principal, never from the request

- [ ] **Step 1: Write the failing tests** in `MyAccountIT`:
  - `myProfile_isTheCallersOwn`, for each role; another clinic's roles of the same person are absent; no national ID or id of any kind in the body.
  - `theLastChange_namesTheLinksMaker`: after a password link, the administrator's name; after an "invite again" too; after a first invite only the date; after the person's own change only the new date; with a login from before V17 neither.
  - `changingIt_keepsThisSession_andEndsTheOthers`: two sign-ins; the answer's token and cookie work; the old tokens and cookies of both don't.
  - `aWrongCurrentPassword_is400_andChangesNothing`: `CURRENT_PASSWORD_WRONG`; sign-in isn't locked after five; the sixth try is 429 `RATE_LIMITED`, also with the right password.
  - `theLimiterDown_refuses`: 503 like the other closed buckets.
  - `anOpenPasswordLink_stopsWorking`: `INVITE_INVALID` after the change.
  - `twoChangesAtOnce_leaveOneSession` (Review Focus 1): two threads with the same access token and the right current password: one 200, the other 401 `SESSION_REVOKED`; the version goes up by one.
  - `aBadNewPassword_is400`: 7 characters, 73 bytes in Arabic letters; neither password appears in the answer or the log.
  - `aClinicInReview`: its administrator reads and changes; `PendingClinicGateIT.SETUP` names the profile, and `PendingClinicSetupTest` both.
- [ ] **Step 2: Run.** Expected: FAIL.
- [ ] **Step 3: Implement.** Limiter first, then `lockById`, then compare, `setPassword(hash, now, null)`, `endAll`, `InviteService.supersede`, a new session from the caller's current roles, eviction after commit. Under the lock the access token's version is compared with the login's before the password is, so the slower of two changes is refused with the filter's own 401.
- [ ] **Step 4: Run** `MyAccountIT`, `PendingClinic*IT`, `RateLimitIT`, `AuthIT`, `mvn -q -B test`. Expected: exit 0 except the contract; regenerate it: two addresses, their types, the new codes.
- [ ] **Step 5: Commit** `feat(staff): my account and changing your own password (API)`

### Task 5: The administrator's pages, and the link's page

**Files:**
- Create: `frontend/src/screens/staff/StaffMemberPage.tsx`, `NewPasswordLinkDialog.tsx`, `InviteAgainPanel.tsx`, `RoleFields.tsx` (the roles and specialty taken out of `InviteStaffPanel`), `staff-member.test.tsx`
- Modify: `StaffAdmin.tsx`, `InviteStaffPanel.tsx`, `RemoveStaffDialog.tsx` (takes `{ personId, fullName } | null`), `StaffHome.tsx`, `StaffLayout.tsx`, `StaffLogin.tsx`, `AcceptInvite.tsx`, `components/admin/InviteLinkPanel.tsx`, `api/clinicAdmin.ts`, `App.tsx`, `i18n/messages.ts`, `styles/admin.css`; their tests

**Interfaces:**
- Consumes: Tasks 2 and 3.
- Produces:
  - `clinicAdminApi.person(personId): Promise<StaffMember>`, `.passwordLink(personId): Promise<InviteLink>`, `.former(): Promise<FormerPerson[]>`, `.inviteAgain(personId, { staffTypes, specialty? }): Promise<InviteLink>`
  - `InviteLinkPanel` gains `purpose?: 'invite' | 'password'`, which chooses its words
  - `AcceptInvite` gains `purpose?: 'invite' | 'password'`
  - routes `/staff/team/:personId` (`StaffGate allow={['ADMIN']}`; in a clinic in review it goes to `/staff/team`) and `/new-password`

- [ ] **Step 1: Write the failing tests:**
  - Member page: the details in `en` and `ar`, dates in Cairo; "None yet" for a doctor without visits, no visits line for a receptionist without any; the email in a `<bdi dir="ltr">`; 404 leads back to the list with `staffAdmin.changed`; a 500 shows "Try again"; `/staff/team/abc` sends nothing and goes to the list.
  - Link: the question first; "Cancel" sends nothing; two quick taps ask once; the link shows once and is gone after closing; the WhatsApp text is the password text; a failure keeps the question open. On your own page no button, and "Change your password in My account" leads to `/staff/account`, also after a reload.
  - Remove: from the page, then back to the list; `LAST_ADMIN` keeps the page.
  - List: names are links, not in a clinic in review; the third tab with its count, hidden in review; "Invite again" shows name and email as text, no role ticked, asks for the specialty with Doctor; after it the person is under Invites.
  - Invite form: `FORMER_STAFF_EMAIL` shows its text at the email field.
  - Sign-in page shows the forgotten-password line. `/new-password#token=…` shows its three texts, empties the address, sends the same request as an invite and revokes the session it gets; a used link reads "This link no longer works" (Review Focus 5); `/invite` keeps its words.
  - The Staff item in the bar leads to `/staff/team` for every administrator and is marked as current on the member page; an administrator without a clinical role who opens `/staff` lands there.
- [ ] **Step 2: Run** `cd frontend && npx vitest run src/screens/staff src/components/admin`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the same, `npm test`, `npm run typecheck`. Expected: exit 0.
- [ ] **Step 5: Commit** `feat(staff): staff member page, password links and former staff`

### Task 6: My account page

**Files:**
- Create: `frontend/src/api/myAccount.ts`, `frontend/src/screens/staff/MyAccount.tsx`, `my-account.test.tsx`
- Modify: `api/staff.ts`, `components/admin/AppHeader.tsx`, `StaffLayout.tsx`, `App.tsx`, `i18n/messages.ts`, `styles/admin.css`

**Interfaces:**
- Consumes: Task 4; `withTabLock`, `staffAuth.restore`, `PasswordField`, `checkPassword`, `passwordTooLong`.
- Produces: `myAccountApi.profile(): Promise<MyProfile>`; `changePassword(current: string, next: string): Promise<void>` in `api/staff.ts`, which adopts the new token; `AppHeader`'s `person.to?: string` makes the name a link; route `/staff/account` for all four roles.

- [ ] **Step 1: Write the failing tests:**
  - For each role: the name in the bar leads here; the details and roles in `en` and `ar`; also in a clinic in review for its administrator. The bars of the operator and the portal have no link.
  - The three password notes: a date only, a date with a name and the warning, nothing at all.
  - The form: empty, too short, over 72 bytes and different repeats each show their text at the field and send nothing; a wrong current password shows at its field and keeps the new ones; `RATE_LIMITED` its text; two quick taps ask once; success empties the fields, says so in a `role="status"`, moves the date to now and removes the warning.
  - `changePassword` holds the tab lock while it asks. On a 401 it lets the lock go, renews once and asks once more; a second 401 leads to sign-in (Review Focus 4). A renewal waiting in another tab uses the new cookie.
  - The password is nowhere in the address, storage or console.
- [ ] **Step 2: Run** `npx vitest run src/screens/staff src/api`. Expected: FAIL.
- [ ] **Step 3: Implement.** `request` is called without its `refresh` option here: `restore` takes the same lock, which can't be taken twice.
- [ ] **Step 4: Run** the same, `npm test`, `npm run typecheck`, `npm run build:live`, `npm run check:no-mock`. Expected: exit 0.
- [ ] **Step 5: Look at it** in a real browser with the real backend, made-up staff, Arabic and English, 1280 px and 390 px wide: the member page, the three tabs, the link's panel and page, My account. Then the whole path with two browsers: forget, link, new password, the first browser signed out; remove, invite again, sign in; change in My account with a second tab open, which keeps working. Expected: both directions read correctly, no sideways scroll, no CSP message.
- [ ] **Step 6: Commit** `feat(staff): my account, with a change of password`

### Task 7: Documents, checks and the pull request

**Files:**
- Modify: `docs/port/PORT-CHECKLIST.md` (the two profile rows in §5.1, STF-R8 and STF-R9, the staff screens), `docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md` (the A9 row links this plan; D15 says how it works now; decision **D25**: an administrator hands over a password link, the person sees who made it, and a login keeps its person), `docs/LATER.md` (a clinic's only administrator who forgot the password; changing a name or email), `README.md` (`/new-password`, `/staff/account`, `PASSWORD_LINK_TTL`)

- [ ] **Step 1: Update the documents** and commit `docs: staff pages and password links`.
- [ ] **Step 2: Run the full suites:** `cd frontend && npm test && npm run typecheck && npm run build:live && npm run check:no-mock`, then `mvn -q verify`. Expected: exit 0 for both.
- [ ] **Step 3: Fresh review.** A fresh reviewer agent on the most capable model reviews the whole range with `requesting-code-review/code-reviewer.md` and the Review Focus above. Critical and Important findings are fixed test-first, then Step 2 again.
- [ ] **Step 4: Push once** and open a draft pull request from `.github/pull_request_template.md`. It says why the contract changed, lists every finding under "Fresh review", and says the release note: staff stay signed in. Report to the owner. It stays a draft until they ask.
