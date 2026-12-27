# CarePath — Closed-Beta Port Checklist

> كل port PR بيقفل بنود من هنا. البند يتقفل لما الكود **والـ test** بتوعه يتنقلوا ويعدّوا على الـ repo الجديد.
> ده inventory بس — **مفيش كود اتكتب أو اتنقل.**

## 0. المصدر والطريقة

| | |
|---|---|
| Legacy repo | `privateCarePath/carePath` (ده اللي بنسميه carepath-legacy) |
| Baseline | `main` @ `7441f2b` (merge PR #116) |
| فروع مش merged اتحسبت | **PR #117** `claude/doctor-credential-registration-amnn3m` @ `60b2cd2` (doctor-credential gate + `V48`)؛ **PR #118** `beta/p1-3-dispute-badge`؛ **PR #119** `beta/p1-2-portal-linked`؛ **PR #120** `beta/p1-1-invite-accept`؛ **PR #121** `beta/p0-1-build-guard` (الـ 4 الأخيرين frontend بس) |
| Endpoints | اتطلعت من كل `*Controller.java` (`@RequestMapping` + `@*Mapping` + `@PreAuthorize`). المجموع في الـ legacy: **139** endpoint |
| Schema | اتعمل replay لـ `V1`–`V47` (SQL) + الـ DDL اللي جوه الـ Java migrations (`V10`، `V11`، `V25`) + `V48` من PR #117 على Postgres 16 فاضي، وبعدين `pg_dump`. يعني الـ schema اللي تحت هو الحالة النهائية الحقيقية، مش قراية للملفات |
| Tests | اتعدّت static: عدد الـ methods اللي عليها `@Test` / `@ParameterizedTest` (الـ parameterized = 1). **ما اتشغلتش.** المجموع في الـ legacy: **1248** test method في **145** class |
| النوع | `unit` = من غير Spring/DB · `TC` = `@SpringBootTest` + Testcontainers Postgres · `slice` = `@WebMvcTest` · `coverage` = scan بالـ reflection على كل الـ endpoints · `ctx` = `ApplicationContextRunner` |

**ملاحظة عن الـ paths:** الـ legacy أصلاً كله تحت `/api/v1` (ADR-003، PR #96)، ومفيش unversioned aliases. عشان كده عمود "الجديد" = **نفسه** إلا لو مكتوب غير كده.

**Legend للـ rules:**
- ✅ موجودة في الـ legacy وعليها test
- ⚠️ موجودة في الـ legacy **من غير test مباشر**
- ❌ **مش موجودة في الـ legacy** (rule مطلوبة للـ Beta، هتتكتب جديدة) — ومفيش test
- 🔀 موجودة بس **مختلفة** عن المطلوب للـ Beta (تتغير وقت النقل)

---

## 🛑 STOP-AND-REPORT #0 — اللي لقيته

الـ 3 شروط بتاعة الـ STOP، واحد واحد:

### (أ) database فيها بيانات patients حقيقية — ❓ مش قادر أتأكد
- مفيش أي seed data حقيقية في الـ repo: الـ migrations فيها `INSERT … SELECT` backfills بس، وجدول `governorate` (27 صف، V42). الـ tests بتستخدم أرقام قومية مصطنعة. `HOW-IT-WORKS.md` § "REAL DATA FOUND" بيقول **None**، و `README.md:417` بيقول "no clinic is live".
- **بس** أنا مقدرش أوصل لأي بيئة شغالة (staging أو غيره). `docker-compose.staging.yml` فيه volume `carepath-staging-pgdata` — **مش عارف فيه إيه.** محتاج تأكيد منك.

### (ب) rules في الـ Beta scope ملهاش أي test — **🔴 لقيت**
| Rule | الوضع في الـ legacy |
|---|---|
| Login limits: IP **60/min** و account **5/min** بـ **HMAC account keys** | ❌ مش موجودة. الـ legacy فيه limiter واحد `login` = **5/min** بيتطبق على الـ IP **وعلى** الـ account بنفس الرقم، والـ account key = `login:user:<facility>:<email>` **plaintext** في الـ memory (`RateLimitFilter.accountKeyFromBody`). مفيش HMAC في أي حتة |
| Superseded visits مش بتظهر في pending review | ❌ مش موجودة. `VisitRepository.findPortalHistory` بيرجّع الـ original والـ amendment الاتنين كـ rows منفصلة، و `PatientPortalService.pendingReviews` بيطلب review على الاتنين. `PortalVisitResponse` مفيهوش `amends_visit_id` ولا marker. (ناحية الـ clinician الـ original بيفضل ظاهر والـ amendments متعششة تحته — ده عليه test) |
| Reset token في الـ URL fragment | ❌ مش موجودة. الـ reset token بيتبعت لـ `EmailNotifier.notifyPasswordReset` (stub بيعمل log بس)، والـ frontend (`PasswordReset.tsx`) مصمم على "كود 6 أرقام" مش link — ومفيش أي fragment |
| Invite token في الـ URL fragment | 🔀 جزئي: الـ backend بيرجّع الـ raw token في الـ JSON (`UserService.invite`، عليه `TODO`). قراية الـ fragment (`/invite#token=…`) موجودة بس في **PR #120** (frontend، مش merged)، وعليها `AcceptInvite.test.tsx` |
| "short-lived" للـ invite | 🔀 الـ invite TTL = **72 ساعة** (`INVITE_TTL`). الـ reset = ساعة. محتاج تحدد الرقم |
| Patient PDF history (محتوى الـ PDF) | ⚠️ `HistoryPdfGenerator` **ملهوش ولا test**. `PdfDocumentTest` (4) بيختبر الـ writer الـ primitive بس. الـ endpoint عليه test authz بس (`PreProductionVerificationIT`: staff token → 403). **والـ PDF بيكتب أي حرف عربي `?`** (`PdfDocument` javadoc) |
| Doctor-credential gate من غير grace | 🔀 الـ gate في PR #117 **فيه** grace window (`DoctorCredentialGateProperties.start-date/grace-until`) + switch `enabled` (dev بيقفله). الـ tests بتاعته موجودة (22) بس 4 منهم بيختبروا الـ grace نفسه. مفيش test بيأكد إن **مفيش** grace |

### (ج) كود في الـ Beta scope بيعتمد على module برّه الـ scope — **🔴 لقيت**
| In-scope | بينادي | برّه الـ scope | الأثر |
|---|---|---|---|
| `PatientService.register` | `GuardianshipService.attest` + `GuardianshipRequiredException` | guardian access | **مريض أقل من 21 (أو INTERDICTED) مش هيتسجل من غير guardianship block.** `ValidPatientRegistration` بيطلبه لما الرقم القومي يطلع قاصر |
| `VisitService.create` → `requireCompanionIfPatientNotFullCapacity` | `CapacityService` + أعمدة `visit.companion_*` (V16) | guardian/companion | **visit لمريض قاصر محتاجة companion person** |
| `PatientReviewService.requireFullCapacity` (PR #75) | `CapacityService` + `person.capacity_override` (V14) | capacity override بيتكتب من flows الـ guardianship | الـ rule نفسها in-scope؛ الـ `CapacityService` نفسه self-contained (بيقرا `Person` بس) |
| `PatientService.getProfile` | `PatientClinicalFactService.activeAllergies/currentNoKnownAllergies` | clinical facts (مش مذكورة في الـ scope خالص — شوف Unknowns) | الـ profile response فيه allergies |
| `MeProfileService.myProfile` | `MyRecordRepository.findClinicalFactsAbout` | clinical facts | |
| `MeController.wards` (`GET /api/v1/me/wards`) | `GuardianshipService.wardsOf` | guardian access | الـ endpoint نفسه يتشال |
| `ClinicStaffService.pending` | `IdDocumentRepository` + `staff_role.id_document_id` FK → `id_document` | ID-document upload (تبع الـ public self-signup) | الـ queue بيعرض link لـ `/api/v1/id-documents/{publicId}/view` — **الـ endpoint ده مش موجود أصلاً** |
| `DoctorCredentialGate` (PR #117) | `PatientClinicalFactService` (record/confirm/deactivate/supersede) | clinical facts | |
| `PortalIdentityBindingIT` (test) | `extends GuardianOtpTestBase` | guardian OTP | الـ test harness نفسه معتمد على guardian code |
| Frontend: ردود العيادة على الـ disputes + الـ void | `screens/work/Worklists.tsx` | **worklists** | الشاشة الوحيدة اللي بتنادي `GET /clinic/disputes`، `GET/POST /visits/{id}/dispute[/responses]`، و `POST /visits/{id}/void` |
| Frontend: `portal.facilities` | `screens/portal/PortalInsurance.tsx` | insurance | الشاشة الوحيدة اللي بتستخدمه |

**مفيش** visits → billing ولا visits → labs. الـ billing/claims/insurance مقفولين في packages بتاعتهم ومحدش من الـ in-scope بيناديهم (اتأكدت بـ grep على كل الـ in-scope services/controllers).

### الأرقام لكل منطقة

| المنطقة | Endpoints | Rules | Test classes | Test methods |
|---|---:|---:|---:|---:|
| 1. Auth | 12 | 24 | 25 | 141 |
| 2. Tenant | 0 (filters) | 9 | 5 | 25 |
| 3. Security | 1 | 15 | 22 | 145 |
| 4. Identity (patients) | 8 | 22 | 23 | 265 |
| 5. Staff / facility / licensing | 24 | 25 | 11 (+3 في PR #117) | 107 (+22) |
| 6. Audit / access_log | 2 | 11 | 9 | 53 |
| 7. Visits | 4 | 13 | 4 | 53 |
| 8. Review / dispute | 6 | 14 | 4 | 39 |
| 9. Portal | 7 | 12 | 3 | 21 |
| 10. PDF | 1 | 5 | 1 | 4 |
| **المجموع** | **65** | **150** | **107 (+3)** | **853 (+22)** |

برّه الـ scope: 66 endpoint (15 controller كاملين = 63، + `register-facility` و `staff/signup` و `me/wards`). مش محسومين (Unknowns): 8 endpoints (clinical facts 6، data export 2). 65 + 66 + 8 = 139. — ✔ D29: الـ 6 بتوع clinical facts اتحسموا (§4.8)، فاضل الـ data export (2).

---

## 1. Auth

### 1.1 Endpoints

| ✓ | Method | Legacy path | الجديد | مين | Ownership / tenant check — فين بالظبط | Frontend |
|---|---|---|---|---|---|---|
| [x] | POST | `/api/v1/auth/login` | نفسه | public (+Turnstile، +rate limit) | مفيش tenant bound؛ الـ facility جاية من الـ body: `AppUserRepository.findByFacilityIdAndEmail` في `AuthService.login`، بعدين `assertFacilityVerified` | `state/session.tsx`، `auth/Login.tsx`، `onboarding/FacilityLogin.tsx` |
| [x] | POST | `/api/v1/auth/accept-invite` | نفسه | public (token) | الـ token بيتدوّر عليه unscoped بالـ hash (`InviteTokenRepository.findByTokenHash`)، `assertFacilityVerified`، وبعدين `TenantContext.set(invite.facilityId)` | `screens/auth/AcceptInvite.tsx` (**PR #120 بس**) |
| [x] | POST | `/api/v1/auth/refresh` | نفسه | public (cookie) | الـ realm والـ facility بيتقروا من الـ `refresh_token` row (`RefreshTokenService.refresh/refreshStaff`) | `api/http.ts` (auto) |
| [x] | POST | `/api/v1/auth/logout` | نفسه | public (cookie) | `RefreshTokenService.revoke` بالـ hash | `state/session.tsx` |
| [x] | POST | `/api/v1/facilities/search` | نفسه | public | safe fields بس (`FacilitySearchService`) — بيستخدمه الـ login عشان يجيب `facility_id` | `auth/Login.tsx`، `onboarding/FacilityLogin.tsx` |
| ~~[ ]~~ | POST | ~~`/api/v1/portal/auth/register`~~ | نفسه | public (+Turnstile، +rate limit) | مفيش tenant. **عمره ما بيربط بـ person** (SEC-1، `PatientAuthService.register`) | `portal/PortalSignup.tsx`  **moved to A7 (D16)** — not ported (D19): nobody registers themselves; replaced by `POST /api/v1/portal/auth/setup` with a desk link (`PortalAuthIT`) |
| [x] | POST | ~~`/api/v1/portal/auth/login`~~ | نفسه | public (+Turnstile، +rate limit) | email global unique | `state/portalSession.tsx`  **moved to A7 (D16)** — ✔ A7 PR 1: `PortalAuthIT.login_afterSetup_works` |
| ~~[ ]~~ | POST | ~~`/api/v1/portal/auth/forgot-password`~~ | نفسه | public (+Turnstile، +rate limit) | نفس الرد سواء الـ email موجود أو لأ؛ الشغل الحقيقي على background thread | `onboarding/PasswordReset.tsx`  **moved to A7 (D16)** — not ported (D19): a new desk link replaces it (`PortalAuthIT.setup_again_changesThePassword_andEndsOldSessions`) |
| ~~[ ]~~ | POST | ~~`/api/v1/portal/auth/reset-password`~~ | نفسه | public (token، +rate limit IP) | token hash، single-use | `onboarding/PasswordReset.tsx`  **moved to A7 (D16)** — not ported (D19): same as forgot-password |
| [x] | POST | ~~`/api/v1/portal/auth/refresh`~~ | نفسه | public (cookie) | من الـ row | `api/http.ts`  **moved to A7 (D16)** — ✔ A7 PR 1: `PortalAuthIT.refresh_rotates_andAReplayEndsTheSession` |
| [x] | POST | ~~`/api/v1/portal/auth/logout`~~ | نفسه | public (cookie) | | `state/portalSession.tsx`  **moved to A7 (D16)** — ✔ A7 PR 1: `PortalAuthIT.logout_endsTheSession`, `portal.test.tsx` |
| [x] | POST | `/api/v1/platform/auth/login` | نفسه | public (+Turnstile، +rate limit) | realm منفصل؛ ~~مفيش refresh token~~ ✔ #6: refresh cookie بيدوّر (30 دقيقة من غير نشاط، 8 ساعات حد أقصى)، `POST /api/v1/platform/auth/refresh` و`/logout` — `PlatformRefreshCookieIT`، `RateLimitFilterTest` | `platform/PlatformLogin.tsx`، `state/platformSession.tsx` |

مفيش staff forgot/reset endpoint في الـ backend، بس `PasswordReset.tsx` بينادي `/api/v1/auth/forgot-password` لما `from="staff"` (هيرجع 404). الـ endpoint `POST /api/v1/auth/register-facility` **برّه الـ scope** (public admin self-signup). ✔ D26: staff `POST /auth/forgot-password` and `/auth/reset-password` exist now.

### 1.2 Business rules / invariants

| ✓ | # | Rule | Class#method | Test | |
|---|---|---|---|---|---|
| [x] | AUTH-R1 | **Login rate limit: IP 60/min + account 5/min، الـ account key = HMAC** | `RateLimitFilter.filterWithBodyKey` + `accountKeyFromBody` | — | ❌ legacy: limiter واحد 5/min للاتنين، key plaintext — ✔ A2: IP 60/min + account 5/min, HMAC keys (`RateLimitPolicy`, `RateLimitFilterTest`) |
| [x] | AUTH-R2 | كل الـ keys بيتعملها consume (الأشد هو اللي بيكسب)؛ 429 `RATE_LIMITED` قبل الـ controller | `RateLimitFilter.allow/reject` | `RateLimitIT.login_isRateLimited_afterTheConfiguredNumberOfAttempts` | ✅ — ✔ A2: `RateLimitFilterTest`, `RateLimitIT` |
| [x] | AUTH-R3 | Portal login 5/min، portal register 3/10min (key = IP + email)، forgot 3/15min (IP + email)، reset 3/15min (IP بس)، platform login = budget الـ staff login بـ buckets منفصلة | `RateLimitFilter.doFilterInternal` + `application.yml carepath.security.rate-limit.*` | `RateLimitIT.portalForgotAndResetPassword_areRateLimited` | ⚠️ register/portal-login/platform-login مالهمش test rate-limit — ✔ A2: staff + platform buckets; portal buckets move to A7 (D16) — ✔ A7 PR 1: portal login and setup limits (`RateLimitIT.portalLogin_isRateLimited`, `RateLimitFilterTest`); no register, forgot or reset to limit |
| [x] | AUTH-R4 | الرقم القومي **عمره ما بيبقى** rate-limit key (عشان الـ counter ميبقاش record للأرقام اللي اتجربت) | `RateLimitFilter` (comments على كل branch) | — | ⚠️ — ✔ A2: no A2 route reads a national ID; keys are IP or HMAC(account) |
| [x] | AUTH-R5 | Client IP: `CF-Connecting-IP` يتصدق بس من Cloudflare ranges | `ClientAddressResolver` | `ClientAddressResolverTest`، `RateLimitClientAddressTest` | ✅ |
| [x] | AUTH-R6 | Lockout: بعد 5 failures → 1 دقيقة، بيتضاعف لحد 30 دقيقة؛ النجاح بيمسح العداد | `LoginAttemptService.recordFailure/lockoutFor/recordSuccess` | `LoginAttemptServiceTest` (8) | ✅ — ✔ A2: `LoginAttemptServiceTest`, `LoginAttemptServiceIT` |
| [x] | AUTH-R7 | الـ lockout بيتشيك **قبل** الـ password، ويعد failures لـ emails مش موجودة كمان (مش enumeration oracle) | `AuthService.login`، `LoginAttemptService.assertNotLocked` | `LoginAttemptServiceTest.countsFailuresForAddressesThatDoNotExist` | ✅ — ✔ A2: `LoginAttemptServiceIT.countsFailuresForAddressesThatDoNotExist` |
| [x] | AUTH-R8 | الـ failure counter بيتكتب في `REQUIRES_NEW` عشان يعيش بعد rollback الـ login | `LoginAttemptService` | — | ⚠️ — ✔ A2: atomic upsert in REQUIRES_NEW; `failureSurvivesOuterRollback` |
| [x] | AUTH-R9 | Unknown email / wrong password / inactive → نفس الرد ونفس التوقيت (dummy BCrypt) في الـ 3 realms | `AuthService.login`، `PatientAuthService.login`، `PlatformAdminService.login` | `LoginFailureUniformityIT` (5)، `AuthServiceLoginTimingTest`، `PlatformAdminLoginTimingTest`، `PatientAuthServiceTest.login_withAWrongPassword_and_withAnUnknownEmail_bothRunBcrypt` | ✅ — ✔ A2: staff + platform (`LoginFailureUniformityIT`, `AuthServiceLoginTimingTest`, `PlatformAdminLoginDefencesTest`); portal → A7 — ✔ A7 PR 1: patients too (`LoginFailureUniformityIT.portalLogin_unknownEmail_wrongPassword_andUnfinishedSetup_lookTheSame`) |
| [x] | AUTH-R10 | Login مرفوض لو الـ facility مش `VERIFIED` (`403 FACILITY_NOT_VERIFIED`، نفس الرسالة لـ PENDING/REJECTED/SUSPENDED) | `AuthService.assertFacilityVerified` | `FacilityVerificationGateIT.login_against*` (3) | ✅ — ✔ A2: `AuthIT.login_toAnUnverifiedFacility_is403` — ✔ #4: a PENDING clinic admits holders of ADMIN (`FacilityAdmission`); everyone else still 403: `PendingClinicAdmissionIT` |
| [x] | AUTH-R11 | مفيش token لحساب كل الـ grants بتاعته PENDING/REJECTED | `AuthService.authResponse` | `StaffJoinFlowIT.pendingRole_authorizesNothing` | ✅ — ✔ A2: `AuthIT.login_withNoActiveGrant_isTheUniform401` |
| [x] | AUTH-R12 | الـ invite token: single-use، بيتخزن SHA-256 hash بس | `AuthService.acceptInvite`، `Tokens.sha256Hex` | `AuthIT.invite_thenAccept_activatesUser_andTokenCannotBeReused` | ✅ — ✔ A2: `InviteIT` |
| [x] | AUTH-R13 | الـ invite token: expiry (حالياً 72h) | `InviteToken.isExpired` | `AuthIT.expiredInviteToken_isRejected` | 🔀 "short-lived" — الرقم محتاج قرار — ✔ A2: 72h (D14), `InviteIT.expiredInvite_isRejected` |
| [x] | AUTH-R14 | **Invite token في الـ URL fragment** (`/invite#token=…`)، يتشال من الـ address bar أول ما يتقرا، ومايرجعش في الـ API response | `UserService.invite` (بيرجّعه في الـ body — TODO)؛ `AcceptInvite.readInviteToken` (PR #120) | `AcceptInvite.test.tsx` (PR #120، frontend) | 🔀 backend لسه بيرجّع الـ token — ✔ A2, changed by D14: link `{APP_BASE_URL}/invite#token=…` returned once, no-store, never logged |
| [x] | AUTH-R15 | Accept-invite بيحوّل الـ PENDING grants لـ ACTIVE وبيرفض facility مش VERIFIED | `AuthService.acceptInvite` | `AuthIT.invite_thenAccept…` | ⚠️ جزء الـ VERIFIED مالوش test — ✔ A2: `InviteIT.acceptForUnverifiedFacility_is403_andTokenStillUsable` — ✔ #4: an ADMIN invite is accepted while PENDING, a staff invite is 403 and works after verification, which extends open invites: `PendingClinicAdmissionIT`, `PlatformFacilityDecisionIT.verify_extendsOpenInvites_evenExpiredOnes` |
| [x] | AUTH-R16 | Reset token: single-use، ساعة، reset بيعمل sign-out لكل الـ sessions وبيحرق باقي الـ links | `PatientAuthService.resetPassword` | `PasswordResetIT` (3) | ✅ (expiry نفسها ⚠️)  — ✔ staff (D26): one hour, once, every session ends, and a new password ends every earlier link: `PasswordResetService`, `PasswordResetIT`; portal: not ported (D19) |
| [x] | AUTH-R17 | **Reset token في الـ URL fragment** | — | — | ❌  — ✔ staff (D26): `/reset-password#token=…`, only its SHA-256 is stored: `PasswordResetIT`, `accept-invite.test.tsx` |
| [x] | AUTH-R18 | Forgot-password مايلمسش account data على الـ request thread (timing) | `PatientAuthService.forgotPassword` | `PatientAuthServiceTest.forgotPassword_*` (2) | ✅  — ✔ staff (D26): 202 first, then the lookup and the email on `mailExecutor`: `PasswordResetIT` |
| [x] | AUTH-R19 | **Rotating refresh tokens:** كل refresh بيستهلك الـ token بـ `UPDATE … SET used_at=:now WHERE id=:id AND used_at IS NULL`؛ اللي يرجع 0 = replay → revoke الـ family كلها | `RefreshTokenRepository.claim`، `RefreshTokenService.refresh/revokeFamily` | `RefreshTokenReuseIT` (2)، `RefreshCookieIT.refresh_rotates_andTheSupersededTokenIsRejected` | ✅ — ✔ A2: `RefreshTokenReuseIT` (incl. concurrent) |
| [x] | AUTH-R20 | الـ revocation بتاعة الـ family بتفضل حتى لو الـ refresh اترفض (`noRollbackFor`) | `RefreshTokenService.refresh` | `RefreshTokenReuseIT.aReplayedToken_isRefused_andTheRevocationOfTheWholeFamilySurvivesTheRefusal` | ✅ — ✔ A2: `RefreshTokenReuseIT` |
| [x] | AUTH-R21 | Refresh بيعيد قراية الـ ACTIVE grants (role اتسحب = يختفي من الـ token الجاي)؛ user inactive أو account SUSPENDED ميعملش refresh | `RefreshTokenService.refreshStaff/refreshPatient` | `RefreshCookieIT`، `SessionRevalidationIT` | ⚠️ مفيش test لـ "grant اتسحب → refresh بيرجّع token من غيره" — ✔ A2: `AuthIT.refresh_afterRevoke_dropsTheRevokedType`, `SessionRevalidationIT` |
| [x] | AUTH-R22 | Refresh cookie: `HttpOnly`، `Secure`، `SameSite=Strict`، path = `/api/v1/auth` أو `/api/v1/portal/auth`، ومش في الـ body | `RefreshCookie` | `RefreshCookieIT` (17) | ✅ — ✔ A2: `RefreshCookieIT` (staff; portal → A7) — ✔ A7 PR 1: `carepath_portal_refresh`, path `/api/v1/portal/auth` (`PortalAuthIT`) |
| [x] | AUTH-R23 | JWT: HS256، key منفصل لكل realm (staff/patient/platform) مشتق من `JWT_SECRET`، `kid` + `iss` + `aud`؛ access TTL 15m، refresh 30d | `JwtService` | `JwtServiceTest` (11)، `JwtPatientTokenTest` (4) | ✅ — ✔ A2: `JwtServiceTest`, `JwtRealmIsolationIT` (patient realm → A7) |
| [x] | AUTH-R24 | Turnstile على الـ public login/register/forgot (لما `TURNSTILE_ENABLED`) | `TurnstileFilter`، `SiteverifyTurnstileVerifier` | `TurnstileFilterTest` (5)، `SiteverifyTurnstileVerifierTest` (12)، `TurnstileChainWiringTest` (3) | ✅ — ✔ A2: `TurnstileFilterTest`, `SiteverifyTurnstileVerifierTest`, `TurnstileChainWiringTest` |

### 1.3 Tests

| Class | # | النوع |
|---|---:|---|
| `web/AuthIT` | 10 | TC |
| `web/PasswordResetIT` | 3 | TC |
| `service/RefreshTokenReuseIT` | 2 | TC |
| `web/RefreshCookieIT` | 17 | TC |
| `web/RateLimitIT` | 4 | TC |
| `security/RateLimiterTest` | 3 | unit |
| `security/RateLimitClientAddressTest` | 2 | unit |
| `security/ClientAddressResolverTest` | 5 | unit |
| `service/LoginAttemptServiceTest` | 8 | unit |
| `web/LoginFailureUniformityIT` | 5 | TC |
| `service/AuthServiceLoginTimingTest` | 2 | unit |
| `service/PatientAuthServiceTest` | 13 | unit |
| `web/PlatformAdminLoginIT` | 4 | TC |
| `service/PlatformAdminLoginDefencesTest` | 5 | unit |
| `service/PlatformAdminLoginTimingTest` | 2 | unit |
| `security/JwtServiceTest` | 11 | unit |
| `security/JwtPatientTokenTest` | 4 | unit |
| `web/SessionRevalidationIT` | 4 | TC |
| `cache/SessionStateCacheTest` | 8 | unit |
| `cache/SessionStateCacheIT` | 3 | TC |
| `web/PreL7SessionMigrationIT` | 2 | TC |
| `security/SiteverifyTurnstileVerifierTest` | 12 | unit |
| `security/TurnstileFilterTest` | 5 | unit |
| `security/TurnstileChainWiringTest` | 3 | slice |
| `web/dto/PasswordHandlingTest` | 4 | unit |

### 1.4 Schema

```
refresh_token
  id bigserial PK
  subject_type varchar(10) NN CHECK IN ('STAFF','PATIENT')
  user_id bigint FK app_user · facility_id bigint FK facility · patient_account_id bigint FK patient_account
  token_hash varchar(64) NN UNIQUE (ux_refresh_token_hash)
  issued_at timestamptz NN default now() · expires_at timestamptz NN
  used_at timestamptz · revoked_at timestamptz · revoked_reason varchar(100)
  CHECK ck_refresh_token_subject: STAFF ⇒ user_id+facility_id NOT NULL, patient_account_id NULL; PATIENT ⇒ العكس
  idx: (user_id) WHERE user_id IS NOT NULL · (patient_account_id) WHERE NOT NULL · (expires_at)

invite_token
  id PK · facility_id NN FK facility · user_id NN FK app_user
  token_hash varchar(64) NN UNIQUE · expires_at NN · used_at · created_at NN default now()
  idx: (user_id)

patient_password_reset_token
  id PK · patient_account_id NN FK patient_account
  token_hash varchar(64) NN UNIQUE · expires_at NN · used_at · created_at NN
  idx: (patient_account_id)

login_attempt
  id PK · identity_key varchar(320) NN UNIQUE   ← شايل "STAFF:<facility>:<email>" plaintext
  consecutive_failures int NN default 0 · first_failure_at · last_failure_at · locked_until
  idx: (last_failure_at)

platform_admin
  id PK · email varchar(255) NN UNIQUE · full_name varchar(200) · password_hash varchar(100) NN
  active bool NN default true · created_at NN
```
(`app_user`، `patient_account`، `facility` تحت في الـ areas بتاعتهم.)

### 1.5 External dependencies

| Dep | فين | ورا interface؟ |
|---|---|---|
| Email (invite / reset / approval) | `EmailNotifier` ← `LoggingEmailNotifier` (stub، `@ConditionalOnMissingBean`) | ✅ interface — **مفيش provider حقيقي.** يعني الـ reset email **مش بيوصل** والـ invite بيتسلم باليد |
| Cloudflare Turnstile | `TurnstileVerifier` ← `SiteverifyTurnstileVerifier` | ✅ |
| Redis (session revalidation cache) | `SessionStateCache` (class، `StringRedisTemplate`) | ❌ concrete class. fail-open لو Redis وقع |
| Rate limiter | `RateLimiter` (class، in-memory) | ❌ concrete class — شوف ADR-002 |

### 1.6 ADR-002 gaps في الكود ده
- [x] **in-memory rate limiter** — `RateLimiter` = `ConcurrentHashMap` per-instance. مع N instances الـ limit بيبقى N×. (`application.yml` نفسه بيقول كده.) (RedisRateLimiter A0; filter wired A2)
- [x] **`recordFailure`** (A2: one `INSERT … ON CONFLICT DO UPDATE`; `LoginAttemptServiceIT.concurrentFailures_areAllCounted`) — `LoginAttemptService.recordFailure` read-modify-write من غير lock ولا atomic increment: اتنين failures في نفس الوقت على row موجود → الاتنين يقروا N ويكتبوا N+1 (lost update). ولو الـ row لسه مش موجود، الـ `DataIntegrityViolationException` بيتبلع والـ failure التاني بيضيع.
- [x] **`TenantContext.clear()`** — `AuthService.acceptInvite` و `RefreshTokenService.refreshStaff` بيعملوا `set` وبعدين `clear()` في `finally` من غير ما يرجّعوا القيمة اللي كانت قبلهم. (شوف Tenant §2.6.) (TenantScope in A0; call sites A2)
- [x] **ShedLock** — `CredentialCleanupService.scheduledCleanup` (`@Scheduled` 03:30) بيشتغل على **كل** instance. (infrastructure A0; no such job yet: `CredentialCleanupService` waits for the purge job in `docs/LATER.md`)
- [x] **seeder race** (A1: `INSERT … ON CONFLICT (email) DO NOTHING`, no email in logs; `PlatformAdminSeederIT`) — `PlatformAdminSeeder.run`: `count() > 0` وبعدين `save` — check-then-insert. اتنين instances بيبدأوا مع بعض → التاني يقع على `ux_platform_admin_email` وده `CommandLineRunner` يعني الـ startup نفسه يفشل. وكمان بيعمل log للـ email بـ INFO.
- [x] (A2: refresh now refuses a non-VERIFIED facility, `AuthIT.refresh_whenFacilitySuspended_is403`) (مش في الجدول بس لاحظته) `RefreshTokenService.refreshStaff` **مش بيشيك** إن الـ facility لسه VERIFIED؛ الـ `FacilityVerificationFilter` هو اللي بيمسكها في الـ request الجاي.

### 1.7 Frontend
`state/session.tsx` (staff login/logout + `me.profile`)، `auth/Login.tsx`، `onboarding/FacilityLogin.tsx`، `state/portalSession.tsx`، `portal/PortalLogin.tsx`، `portal/PortalSignup.tsx`، `onboarding/PasswordReset.tsx` (3 routes: `/forgot` و `/facility/forgot` و `/portal/forgot` — الـ portal بس حقيقي)، `platform/PlatformLogin.tsx`، `api/http.ts` (refresh تلقائي، cookie paths). `AcceptInvite.tsx` في PR #120 بس.
- الـ frontend **default = mock mode** (`VITE_API_MODE`)؛ PR #121 بيمنع production build مش live.
- الـ frontend **مش بيبعت `Idempotency-Key`** خالص.

---

## 2. Tenant

### 2.1 Endpoints
مفيش endpoints. الـ area دي filters + aspect + base classes.

### 2.2 Business rules / invariants

| ✓ | # | Rule | Class#method | Test | |
|---|---|---|---|---|---|
| [x] | TEN-R1 | الـ tenant = `facility_id` من الـ staff JWT، بيتربط في `ThreadLocal` وبيتمسح في `finally` حتى لو الـ handler رمى exception | `TenantFilter.doFilterInternal` | `TenantFilterTest` (4) | ✅ |
| [x] | TEN-R2 | `set(null)` ممنوع؛ "مفيش tenant" = `clear()` بس (`ThreadLocal.remove`) | `TenantContext.set/clear` | `TenantContextTest` (3) | ✅ |
| [x] | TEN-R3 | كل `TenantScopedRepository` بيشغّل Hibernate filter بالـ facility | `TenantFilterAspect.enableTenantFilter` | `TenantIsolationIT` (4، في `TenantIsolationTestBase`) | ✅ |
| [x] | TEN-R4 | `findById` مقفول هو كمان (الـ "by-ID hole") — cross-facility = 404 مش 403 | `TenantAwareJpaRepository` | `TenantIsolationTestBase.findById_seesOwnRows_andNeverAnotherFacilitys`، `AuthIT.jwtFromFacilityA_cannotReadFacilityBUser`، `PatientIT.profile_ofAnotherFacilitysPatient_is404_notALeak` | ✅ (A0: TenantIsolationIT; endpoint 404 tests A1/A2/A4) |
| [x] | TEN-R5 | الـ insert بيتختم بـ `facility_id` من الـ context؛ أي قيمة spoofed بتتكتب فوقها | `TenantScopedEntity` | `TenantIsolationTestBase.save_withSpoofedFacilityId_isOverriddenByTenantContext` | ✅ |
| [x] | TEN-R6 | `/api/v1/portal/**` و `/api/v1/platform/**` مش بيتربطلهم tenant؛ الـ visibility في الـ portal من `patient_account_link` بس | `TenantFilter.shouldNotFilter` | `PatientPortalIT` | ✅ — ✔ A1 (portal half: A6+) — ✔ #4: `GET /api/v1/clinic/status` is tenant-bound like every clinic call |
| [x] | TEN-R7 | **Fail-open:** لو مفيش tenant، الـ aspect بيشغّل الـ query **من غير filter** | `TenantFilterAspect.enableTenantFilter` (`if (facilityId == null) return proceed()`) | `TenantFilterTest.noAuthenticationProceedsUnscoped` (على الـ filter، مش الـ aspect) | 🔀 الـ portal معتمد على السلوك ده (`visits.findById` unscoped + فلترة بالـ links). محتاج قرار: نخليه fail-closed ونعمل repository unscoped صريح للـ portal (fail-closed per D5; TenantFailClosedIT) |
| [x] | TEN-R8 | الـ repositories اللي **مش** tenant-scoped (`StaffRoleRepository`، `PatientAccountRepository`، `PatientAccountLinkRepository`، `InviteTokenRepository`، `RefreshTokenRepository`، `PersonRepository`، الـ doctor-credential repos) معتمدة إن كل query تاخد `clinicId`/`personId` صريح | convention (مثلاً `StaffRoleRepository.findByIdAndClinicId`) | `StaffJoinFlowIT.theApprovalQueue_neverCrossesClinics` | ⚠️ convention مش enforcement (`HOW-IT-WORKS.md` §9 weak point 5) — ✔ A1: as a test, `StaffRoleRepositoryScopeTest` (R1) |
| [x] | TEN-R9 | **Verified clinics بس:** أي authenticated request على facility مش `VERIFIED` → `403 FACILITY_NOT_VERIFIED`، حتى لو الـ token اتعمل قبل الـ suspension | `FacilityVerificationFilter.doFilterInternal` | `FacilityVerificationGateIT.aTokenMintedBeforeSuspension_isRejectedByTheRequestFilterAfterSuspension` | ✅ (الـ portal مش بيعدي على الـ filter ده — شوف Unknowns) — ✔ A1: `FacilityVerificationGateIT` — ✔ #4: a PENDING clinic's ADMIN token passes only the setup allowlist (`PendingClinicSetup`); every other endpoint stays 403: `PendingClinicGateIT.everyOtherEndpoint_isRefused_whilePending` |

### 2.3 Tests

| Class | # | النوع |
|---|---:|---|
| `tenant/TenantContextTest` | 3 | unit |
| `tenant/TenantFilterTest` | 4 | unit |
| `tenant/TenantIsolationIT` (+`TenantIsolationTestBase`) | 4 | TC |
| `web/FacilityVerificationGateIT` | 13 | TC |
| `config/FilterOrderTest` | 1 | unit |

(وكمان الـ cross-facility tests في `AuthorizationNegativeIT` — محسوبة تحت Security.)

### 2.4 Schema
مفيش جداول خاصة. كل جدول tenant-owned فيه `facility_id bigint NOT NULL REFERENCES facility(id)`. Entities عليها `@Filter`: `AccessLog`، `AppUser`، `Department`، `Facility`، `InviteToken`، `Patient`، `PatientAccount`، `PatientAccountLink`، `Visit`، `VisitReview`، `VisitReviewResponse`، `VoidedVisit` (+ entities برّه الـ scope).

### 2.5 External dependencies
مفيش.

### 2.6 ADR-002 gaps
- [x] **`TenantContext.clear()`** — `AuthService.acceptInvite` (`:277`/`:301`) و `RefreshTokenService.refreshStaff` (`:153`/`:168`) بيعملوا `TenantContext.set(x)` … `finally { TenantContext.clear(); }`. لو فيه tenant كان متربط قبلهم، بيتمسح بدل ما يرجع. النهارده الاتنين على public endpoints فمفيش outer tenant، بس الـ pattern نفسه هش. الصح: save/restore (أو scope object). (TenantScope in A0; call sites A2)
- [x] **TEN-R7 fail-open** (فوق). (fail-closed per D5; TenantFailClosedIT)

### 2.7 Frontend
مفيش شاشة. الـ `FACILITY_NOT_VERIFIED` بيظهر في `onboarding/FacilityLogin.tsx` (`facilityApplication.reviewFromError`).

---

## 3. Security (chains، authz coverage، secrets، logging)

### 3.1 Endpoints

| ✓ | Method | Legacy path | الجديد | مين | Check | Frontend |
|---|---|---|---|---|---|---|
| [x] | GET | `/api/v1/health` | نفسه | public | — | — |

(وكمان: `/actuator/**` → `ROLE_ACTUATOR` بـ HTTP Basic، و `health` public؛ `/v3/api-docs` → `ROLE_ADMIN`، ومقفول في `application-prod.yml`.)

### 3.2 Business rules / invariants

| ✓ | # | Rule | Class#method | Test | |
|---|---|---|---|---|---|
| [x] | SEC-R1 | 4 filter chains (actuator / portal / platform / staff)، كل واحدة `anyRequest().denyAll()` في الآخر | `SecurityConfig.*SecurityFilterChain` | `DenyByDefaultSecurityTest` (11) | ✅ (DenyByDefault 9/11; SPA cases → SPA phase) |
| [x] | SEC-R2 | كل endpoint يا عليه `@PreAuthorize` يا في الـ public allowlist، ومفيش الاتنين | `SecurityConfig` | `AuthorizationCoverageTest.everyEndpointIsAuthorizedOrExplicitlyPublic/noEndpointIsBothAnnotatedAndPublic/publicAllowlistHasNoStaleEntries` | ✅ |
| [x] | SEC-R3 | كل endpoint تحت `/api/v1` | — | `AuthorizationCoverageTest.everyEndpointIsVersioned` | ✅ |
| [x] | SEC-R4 | Realm separation: patient token مرفوض على staff، staff على portal/platform، platform على patient/document | JWT `aud` + chain roles | `PatientPortalIT.patientToken_isRejectedByEveryStaffEndpoint/staffToken_isRejectedByEveryPortalEndpoint`، `FacilityVerificationGateIT.aStaffJwt_is403OnEveryPlatformEndpoint`، `AuthorizationNegativeIT` | ✅ — ✔ A7 PR 1: all three realms (`JwtRealmIsolationIT`) |
| [x] | SEC-R5 | ADMIN **مالوش clinical read**؛ الصلاحيات = union الـ ACTIVE grants (person ممكن يبقى ADMIN + DOCTOR بـ grantين) | `GrantedAuthority` derivation في `JwtAuthenticationFilter` | `GrantedAuthorityDerivationTest` (12)، `StaffJoinFlowIT.adminOnlyToken_is403FromEveryClinicalEndpoint`، `AuthorizationNegativeIT.adminIsNotClinicalStaff` | ✅ — ✔ A11: `EveryEndpointNegativeIT` (كل endpoint بالـ role الغلط)، `PortalAccessIT.anOwnerWhoIsAlsoADoctor_doesBothSteps` (union) |
| [x] | SEC-R6 | Session revalidation على كل request (grant اتسحب / account اتقفل → `401 SESSION_REVOKED` من الـ request الجاي)، cached في Redis ثواني | `SessionRevalidationFilter`، `SessionStateCache` | `SessionRevalidationIT` (4) | ✅ — ✔ A11: `SessionRevalidationIT` |
| [x] | SEC-R7 | CORS: exact origins بس، مفيش wildcard، empty = مفيش origin | `SecurityConfig.corsConfigurationSource` | — | ⚠️ — ✔ A11: `CorsPolicyTest`، `CorsEmptyOriginsTest`، `RequiredSecretsEnvironmentPostProcessorTest` (الـ startup بيقف لو فيه `*`) |
| [x] | SEC-R8 | Security headers | `SecurityConfig` | `SecurityHeadersIT` (2) | ✅ — ✔ A11: `SecurityHeadersIT`، والـ release check (ZAP) على الـ setup الحقيقي |
| [x] | SEC-R9 | الـ startup يفشل لو أي secret ناقص (`JWT_SECRET`، `NATIONAL_ID_PEPPER`، `NATIONAL_ID_ENCRYPTION_KEY`، …) | `RequiredSecrets`، `RequiredSecretsEnvironmentPostProcessor` | `RequiredSecretsTest` (6)، `RequiredSecretsEnvironmentPostProcessorTest` (10) | ✅ |
| [x] | SEC-R10 | Production logging fails closed (مفيش DEBUG على packages فيها PHI) | `ProductionLoggingGuard` | `ProductionLoggingGuardTest` (7) | ✅ |
| [x] | SEC-R11 | PHI masking في الـ logs (message + throwable) | `PhiMasker`، `MaskingMessageConverter`، `MaskingThrowableConverter`، `LogSanitizer` | `PhiMaskerTest` (8)، `LogMaskingPipelineTest` (5)، `SensitiveToStringTest` (3) | ✅ — ✔ A11: `LogPrivacyIT`: مفيش حاجة خاصة بتتكتب في الـ log أصلًا، فالـ masking converters اتشالت (D28) |
| [x] | SEC-R12 | Validation errors مابترجعش القيمة اللي اتبعتت (no echo) وبشكل موحد | `GlobalExceptionHandler` | `ValidationErrorShapeTest` (5)، `ValidationFailureLeakIT` (1) | ✅ |
| [x] | SEC-R13 | Unknown JSON fields بتترفض (mass-assignment) | Jackson config | `UnknownFieldRejectionTest` (9) | ✅ |
| [x] | SEC-R14 | Load shedding: bulkhead + rate limiter per-instance على lookup وغيره (by design per-instance) | `ResilienceInstances`، resilience4j config | `ResilienceAspectTest` (4)، `ResilienceIT` (4)، `LoadSheddingResponseTest` (6) | ✅ — ✔ A11: اتشال (D28): الـ requests محدودة لكل شخص وعنوان (`RateLimitIT`)، والـ PDF له حد لوحده |
| [x] | SEC-R15 | OpenAPI spec = build artifact؛ CI يفشل لو `openapi.json` مش متطابق | `OpenApiConfig` | `OpenApiSpecIT` (3)، `ApiDocsSecurityTest` (3) | ✅ — ✔ A11: بدله `docs/api/contract.txt` و `ApiContractTest` (D28) |

### 3.3 Tests

| Class | # | النوع |
|---|---:|---|
| `security/AuthorizationCoverageTest` | 5 | coverage |
| `security/DenyByDefaultSecurityTest` | 11 | slice |
| `web/AuthorizationNegativeIT` | 26 | TC (endpoint-coverage سلبي) |
| `security/GrantedAuthorityDerivationTest` | 12 | unit |
| `web/SecurityHeadersIT` | 2 | TC |
| `web/ApiDocsSecurityTest` | 3 | slice |
| `config/RequiredSecretsTest` | 6 | unit |
| `config/RequiredSecretsEnvironmentPostProcessorTest` | 10 | unit |
| `config/ProductionLoggingGuardTest` | 7 | unit |
| `logging/PhiMaskerTest` | 8 | unit |
| `logging/LogMaskingPipelineTest` | 5 | unit |
| `logging/SensitiveToStringTest` | 3 | unit |
| `web/ValidationErrorShapeTest` | 5 | unit |
| `web/ValidationFailureLeakIT` | 1 | TC |
| `web/dto/UnknownFieldRejectionTest` | 9 | unit |
| `web/PreProductionVerificationIT` | 9 | TC |
| `web/FinalVerificationIT` | 5 | TC |
| `web/HealthControllerTest` | 1 | slice |
| `web/OpenApiSpecIT` | 3 | TC |
| `resilience/ResilienceAspectTest` | 4 | ctx |
| `web/ResilienceIT` | 4 | TC |
| `web/LoadSheddingResponseTest` | 6 | slice |

### 3.4 Schema
مفيش جداول. **`carepath_app` role:** الـ migrations بتعمل `REVOKE UPDATE, DELETE` / `GRANT` لـ `carepath_app` في 24 migration لو الـ role موجود، بس `V1` مش بيدي الـ role أي grant على `patient`، `app_user`، `access_log`، `facility`، `department` (`HOW-IT-WORKS.md` §9 #6). ولا compose file بيستخدمه. في الـ V1 الجديد: الـ grants تتكتب كاملة من الأول.

### 3.5 External dependencies
Cloudflare (IP ranges + Turnstile، `deploy/cloudflare/*.tf`)، Redis (session cache، fail-open).

### 3.6 ADR-002 gaps
- [x] in-memory rate limiter (نفس §1.6). (RedisRateLimiter A0; filter wired A2)
- [ ] resilience4j limiters per-instance — **by design** (بيحمي pools per-instance)، مش gap.

### 3.7 Frontend
`components/PermissionDenied` (+ `PermissionDenied.test.tsx`)، و `state/session.tsx` بيبني الـ navigation من الـ staff types.

---

## 4. Identity (patient register / search / edit، national ID)

### 4.1 Endpoints

| ✓ | Method | Legacy path | الجديد | مين | Ownership / tenant check — فين بالظبط | Frontend |
|---|---|---|---|---|---|---|
| [x] | POST | `/api/v1/patients` | نفسه | DOCTOR، NURSE، RECEPTIONIST (`EMERGENCY_UNIDENTIFIED` = DOCTOR/NURSE بس) | `facility_id` بيتختم من الـ context (`TenantScopedEntity`)؛ duplicate check per-facility (`PatientService.findExactDuplicate`) | `staff/AddPatient.tsx` — ✔ A4: `PatientRegisterIT` (23). `EMERGENCY_UNIDENTIFIED` is its own endpoint here, `POST /patients/without-id` (DOCTOR/NURSE): see the note under 4.2 |
| [x] | POST | `/api/v1/patients/lookup` | نفسه | DOCTOR، NURSE، RECEPTIONIST (+rate limit 10/min، +bulkhead) | hash → person → `PatientRepository` (tenant-filtered)؛ miss = 404 واحد | `components/FindPatient.tsx` — ✔ A4: 10/min per staff role, fail closed; `PatientFindIT.lookup_*` |
| [x] | GET | `/api/v1/patients/search` | نفسه | DOCTOR، NURSE، RECEPTIONIST | `PatientRepository.searchLimited` tenant-filtered | `components/PatientSearchBox.tsx` — ✔ A4: `PatientFindIT.search_*`; screen `screens/patients/PatientsPage.tsx` |
| [x] | GET | `/api/v1/patients/{id}` | نفسه | DOCTOR، NURSE، RECEPTIONIST | `PatientRepository.findById` (tenant) → 404 | `staff/PatientProfile.tsx`، `staff/LogVisit.tsx`، `staff/PrintSummary.tsx` — ✔ A4: `PatientFindIT.profile_*`; screens `screens/patients/PatientFile.tsx`, `VisitPrintPage.tsx` (A9) |
| [x] | PATCH | `/api/v1/patients/{id}` | نفسه | DOCTOR، NURSE، RECEPTIONIST | نفسه + immutable fields | `staff/DetailsTab.tsx` — ✔ A4: `PatientUpdateIT` (9); `screens/patients/EditDetailsDialog.tsx` |
| [—] | POST | `/api/v1/patients/{id}/reveal-identity` | نفسه | DOCTOR، NURSE، RECEPTIONIST (+rate limit مشترك مع self-reveal) | tenant filter على الـ patient؛ audit **قبل** الرد | `staff/PatientHeader.tsx` — not ported (D17): no number is stored to reveal (ID-R18) |
| [—] | POST | `/api/v1/me/reveal-identity` | نفسه | `isAuthenticated()` | الـ person من الـ token | `staff/Account.tsx` — not ported (D17), as ID-R18 |
| [ ] | POST | `/api/v1/persons/preview` | نفسه | public (+rate limit IP) | decode بس، مفيش DB | `staff/AddPatient.tsx` — not in A3/A4: the new-patient form decodes the number in the browser (`screens/patients/shared.ts`), and the server derives the fields on register |

### 4.2 Business rules / invariants

| ✓ | # | Rule | Class#method | Test | |
|---|---|---|---|---|---|
| [x] | ID-R1 | الرقم القومي بيتعمله decode (طول، format، تاريخ مستحيل، century digit، governorate من 27 + مولود برّه، sex parity) قبل أي DB | `NationalIdParser`، `NationalIdService.requireValid` | `NationalIdParserTest` (19، كتير منهم parameterized)، `PatientServiceTest.register_rejectsA*` (3) | ✅ — ✔ A4: existing `NationalIdParser`; `PatientRegisterIT.register_invalidNationalId_is400OnNationalId` |
| [x] | ID-R2 | Check digit (weighted mod-11، **مش متأكد منه رسمياً**) وراه runtime switch | `NationalIdParser` + `application.yml:270` | `NationalIdParserTest`، `PatientAuthServiceTest.register_whenTheCheckDigitFails_isRejected` | ✅ (الـ algorithm نفسه unverified) — ✔ A4: same parser and switch as the clinic ID check (algorithm still unverified) |
| [x] | ID-R3 | تاريخ الميلاد والنوع والمحافظة **derived من الرقم بس**، مش input | `PatientService.register` | `NationalIdDerivedFieldsIT` (14)، `PatientServiceTest.register_persistsANationalIdPatient_withDerivedDemographics…` | ✅ — ✔ A4: `register_byNationalId_derivesBirthDateSexAndGovernorate_andNeverReturnsTheNumber` |
| [x] | ID-R4 | **National-ID hash = SHA-256(pepper ‖ trim(id))**، الـ pepper في الـ config بس | `NationalIdHasher.hash` | `NationalIdHasherTest` (5) | ✅ — ملاحظة: concatenation مش HMAC (شوف Unknowns) — ✔ A1: **HMAC-SHA256** (D9), `NationalIdHasherTest` (7) |
| [—] | ID-R5 | نسخة reversible: AES-256-GCM في `person.national_id_enc`، والـ `person_id` داخل في الـ GCM tag (ciphertext اتنقل لـ row تاني = فشل) | — | — | not ported (D17): الـ column اتشال في V4، والرقم مش بيتخزن غير كـ HMAC fingerprint |
| [x] | ID-R6 | مفيش plaintext national ID في أي column ولا response ولا `toString()`؛ masked بس (`national_id_masked`) | entity `toString`، DTO `toString` | `PersonToStringTest`، `V4DropReversibleNationalIdIT`؛ DTO cases A4 | ✅ — masked column dropped (D17): مفيش masked كمان، الـ UI بيعرض badge "verified" |
| [x] | ID-R7 | Person = spine: نفس الرقم = نفس الـ person عبر كل الـ clinics والـ roles | `PersonIdentityService.findOrCreate` | `StaffJoinFlowIT.signup_forANationalIdThatIsAlreadyAPatient_attachesToThatPersonAndCreatesNoDuplicate` | ✅ — ✔ A4: `register_sameNationalIdAtAnotherClinic_reusesThePerson` |
| [x] | ID-R8 | `national_id` مايتغيرش بعد ما يتسجل | `PersonIdentityService.attachNationalId` (`ImmutableFieldException`) | — | ⚠️ — ✔ A4: the patient file has no national ID field; changing the identifier type is `400 IMMUTABLE_FIELD` (`PatientUpdateIT.update_changingIdentifierType_is400Immutable`) |
| [x] | ID-R9 | patient واحد لكل person في كل facility (`ux_patient_facility_person`)؛ نفس الرقم مسموح في facility تانية | `PatientService.findExactDuplicate` + constraint | `PatientIT.register_rejectsADuplicateNationalId_inTheSameFacility/register_allowsTheSameNationalId_inADifferentFacility` | ✅ — ✔ A4: `V7PatientsAccessLogIT.patient_samePerson*`, `concurrentRegistration_ofTheSamePerson_yieldsOneCreatedAndOneExists` |
| [x] | ID-R10 | Exact duplicate → `409` hard ومعاه الـ patient الموجود | `PatientService.register` | `PatientServiceTest.register_onExactPersonMatch_isAHardBlockCarryingTheExistingPatient` | ✅ — ✔ A4: `register_samePersonTwice_is409PatientExists_withMatch` |
| [x] | ID-R11 | Fuzzy duplicate (normalized name + birth date) → `409` soft، يتعدّى بـ `acknowledge_duplicate_warning` | `PatientService.findFuzzyDuplicates` | `PatientServiceTest.register_onFuzzyNameAndBirthDateMatch…`، `register_acknowledgingTheWarning…` | ✅ — ✔ A4: name + mobile or name + birth date; `register_sameNameAndPhone_is409PossibleDuplicate_thenAcknowledgeCreates`, `register_sameNormalisedNameAndBirthDate_is409PossibleDuplicate` |
| [x] | ID-R12 | **Arabic normalization (F3):** NFKC → شيل invisible/tatweel → شيل الحركات + superscript alef → `أ إ آ ٱ→ا`، `ى→ي`، `ة→ه`، `ؤ→و`، `ئ→ي`، شيل `ء` → أرقام عربية-هندية → collapse spaces + lowercase → fold `عبد ال…` | `ArabicNameNormalizer.normalize/foldCompoundPrefixes` | `ArabicNameNormalizerTest` (25)، `PatientServiceTest.register_flags*` (7) | ✅ — ✔ A4: `ArabicNameNormalizerTest` (26) |
| [x] | ID-R13 | الاسم المكتوب بيتخزن زي ما هو، والـ key المتطبّع جنبه في `patient.normalized_full_name` (NOT NULL، GIN trigram) | `PatientService.register` | `PatientSearchQueryIT.theEnteredNameIsStoredExactlyAsGiven_besideItsKey` | ✅ — ✔ A4: `patient.normalized_full_name` + GIN trigram (`V7PatientsAccessLogIT.trigramIndexExists`) |
| [x] | ID-R14 | الـ compound fold بـ config (`PatientNameMatchProperties.foldCompoundPrefixes`) — **static mutable global** | `ArabicNameNormalizer.configureCompoundFold` | `RefoldNormalizedNamesIT` (4) | 🔀 static state، يتحول لـ bean — ✔ A4: now a Spring bean, no static state (`theFoldCanBeTurnedOffForARevert`) |
| [x] | ID-R15 | Search: الاسم إجباري + qualifier واحد على الأقل (birth date / phone / gender)؛ دايماً list (مفيش auto-resolve)؛ cap + `truncated` | `PatientService.search`، `PatientRepository.searchLimited` | `PatientServiceTest.search_*` (8)، `PatientSearchQueryIT` (10)، `PatientIT.search_*` (2) | ✅ — ملاحظة: `like concat('%', :name, '%')` مش بيعمل escape لـ `%` و `_` — ✔ A4: cap 50 + `truncated`, `%` and `_` escaped (`search_treatsPercentAndUnderscoreLiterally`, `search_capsAt50_withTruncated`) |
| [x] | ID-R16 | Lookup miss بنوعيه (رقم مش موجود / person موجود بس مش في الـ facility) = نفس الـ 404 | `PatientService.lookup` | `PatientServiceTest.lookup_onEitherKindOfMiss_throwsAnIdenticalNotFound` | ✅ — ✔ A4: `lookup_patientOfAnotherClinic_isTheSame404` |
| [x] | ID-R17 | Lookup cache في Redis: key فيه الـ facility، بيخزن patient id بس، fail-open | `PatientLookupCache` | `PatientLookupCacheTest` (18)، `PatientLookupCacheIT` (6)، `PatientLookupCacheUnavailableIT` (5) | ✅ — ✔ A4: `PatientLookupCacheTest` (6), `PatientLookupCacheUnavailableIT`, `lookup_cachedIdOfAnotherClinic_fallsThrough` |
| [—] | ID-R18 | Reveal identity: audit **قبل** الرد، rate limit per caller، نفس الرد لـ "مش موجود" و "مش بتاعك" | — | — | not ported (D17): مفيش رقم محفوظ يتكشف؛ الـ verification بيبقى بالكارت نفسه |
| [x] | ID-R19 | PATCH: immutable fields (identity) بترجع `ImmutableFieldException` | `PatientService.update` | `PatientClinicalDemographicIT` (13، جزء منه) | ✅ — ✔ A4: `PatientUpdateIT.update_changingIdentifierType_is400Immutable` |
| [ ] | ID-R20 | `photo_url` لازم https | `SafePhotoUrl` validator | `SafePhotoUrlTest` (3)، `PatientIT.register_refusesAPhotoUrlThatIsNotHttps…` | ✅ — not in A3/A4: V7 has no photo column (Unknown #14) |
| [ ] | ID-R21 | Capacity: full ⇔ override=RESTORED، أو (مفيش override و السن ≥ 21)؛ INTERDICTED = لأ؛ مفيش birth date = "unknown" | `CapacityService.isFullCapacity/isCapacityUnknown` | `CapacityServiceTest` (29) | ✅ — not in A3/A4: patients under 21 are refused instead (`422 MINOR_NOT_SUPPORTED_IN_BETA`) |
| [ ] | ID-R22 | تسجيل قاصر / INTERDICTED محتاج guardianship block | `PatientService.register` + `ValidPatientRegistration` | `GuardianshipIT` (برّه الـ scope) | 🔀 **dependency برّه الـ scope** — قرار مطلوب — not in A3/A4: minors refused in Beta (`register_under21_is422Minor`); guardianship later |

`EMERGENCY_UNIDENTIFIED` (placeholder identity، `pending_completion`) was in the same endpoint in the old system. ✔ Ported (2026-12-23) as **files without an ID**, spec `2026-12-23-emergency-patients-design.md`:

- `POST /patients/without-id` opens the file (DOCTOR/NURSE), `GET /patients/without-id` lists the ones that wait: `PatientWithoutIdIT`.
- `POST /patients/{id}/identity` adds the ID to the same file: `PatientAddIdentityIT`.
- `POST /patients/{id}/link` and `/unlink` (DOCTOR): the visits show in the patient's own file and their portal: `PatientLinkIT`, `PortalLinkedFileIT`.
- What differs: no invented "Unidentified Patient" person and no random ID, the file has no person until the ID is added (`V16`); visits are never moved or copied.
- Not ported: the guardian block (ID-R22), because patients under 21 are refused in Beta.

### 4.3 Tests

| Class | # | النوع |
|---|---:|---|
| `patient/NationalIdParserTest` | 19 | unit |
| `security/NationalIdHasherTest` | 5 | unit |
| `security/NationalIdCipherTest` | 13 | unit — not ported (D17) |
| `patient/ArabicNameNormalizerTest` | 25 | unit |
| `repository/PatientSearchQueryIT` | 10 | TC |
| `migration/NormalizedNameBackfillIT` | 4 | TC (migration — مش هيتنقل) |
| `migration/RefoldNormalizedNamesIT` | 4 | TC (migration — مش هيتنقل) |
| `service/PatientServiceTest` | 33 | unit |
| `web/PatientIT` | 11 | TC |
| `web/EncryptedNationalIdIT` | 16 | TC — not ported (D17) |
| `web/NationalIdDerivedFieldsIT` | 14 | TC |
| `web/PlaintextNationalIdRemovedIT` | 9 | TC |
| `service/RevealIdentityServiceTest` | 9 | unit — not ported (D17) |
| `web/dto/NationalIdRedactedInToStringTest` | 12 | unit |
| `web/dto/NoPlaintextNationalIdInResponsesTest` | 2 | unit |
| `cache/PatientLookupCacheTest` | 18 | unit |
| `cache/PatientLookupCacheIT` | 6 | TC (+Redis) |
| `cache/PatientLookupCacheUnavailableIT` | 5 | TC |
| `capacity/CapacityServiceTest` | 29 | unit |
| `web/PatientClinicalDemographicIT` | 13 | TC (جزء منه clinical facts) |
| `journey/PatientJourneyIT` | 3 | TC |
| `journey/ProvisionalPatientJourneyIT` | 2 | TC |
| `web/validation/SafePhotoUrlTest` | 3 | unit |

### 4.4 Schema

```
person
  id bigserial PK
  national_id_hash varchar(64)        UNIQUE WHERE NOT NULL (ux_person_national_id_hash)
  national_id_masked varchar(20) · national_id_enc bytea
  full_name varchar(200) NN · date_of_birth date · gender char(1) · birth_governorate varchar(50)
  phone varchar(30) · email varchar(255) · created_at timestamptz NN default now()
  capacity_override varchar(20) CHECK NULL OR IN ('NONE','INTERDICTED','RESTORED')

patient
  id PK · facility_id NN FK facility · person_id NN FK person
  identifier_type varchar(20) NN CHECK IN ('NATIONAL_ID','PASSPORT','OTHER')
  identifier_value varchar(50)                     ← NULL دايماً لـ NATIONAL_ID
  full_name varchar(200) NN · normalized_full_name varchar(200) NN
  birth_date date · gender char(1) · birth_governorate varchar(50) · governorate varchar(50)
  phone varchar(30) · photo_url varchar(500) · address text · occupation varchar(100)
  marital_status varchar(20) CHECK IN ('SINGLE','MARRIED','DIVORCED','WIDOWED')
  emergency_contact_name varchar(200) · emergency_contact_phone varchar(20) · emergency_contact_relation varchar(50)
  blood_type varchar(3) CHECK IN ('A+','A-','B+','B-','AB+','AB-','O+','O-')
  insurance_provider varchar(100) · insurance_number varchar(50)     ← insurance (برّه الـ scope) — شوف Unknowns
  mrn varchar(30)                                                    ← مفيش كود بيكتبه
  pending_completion bool NN default false · created_at NN
  UNIQUE (facility_id, person_id) · UNIQUE (facility_id, mrn)
  UNIQUE (facility_id, identifier_type, identifier_value) WHERE identifier_type <> 'NATIONAL_ID'
  idx: (person_id) · (facility_id) WHERE pending_completion · GIN (normalized_full_name gin_trgm_ops)
  extension: pg_trgm
```

### 4.5 External dependencies
Redis (`PatientLookupCache` — concrete class، fail-open، ❌ مش interface). مفيش غيره.

### 4.6 ADR-002 gaps
مفيش مباشرة. (الـ lookup rate limit = in-memory، §1.6.)

### 4.7 Frontend
`components/FindPatient.tsx` (lookup)، `components/PatientSearchBox.tsx` (search)، `components/NationalIdField.tsx` + `NationalIdReadout.tsx` + `api/nationalId.ts` (validation على الـ client: blocking checks + check digit advisory)، `staff/AddPatient.tsx` (create + preview — **وبينادي `patients.recordClinicalFact`**)، `staff/PatientProfile.tsx`، `staff/DetailsTab.tsx` (PATCH)، `staff/PatientHeader.tsx` (reveal)، `staff/Account.tsx` (self reveal).

### 4.8 Allergies (the old "clinical facts", D29)

Spec `2026-12-27-allergies-design.md`. Only allergies came over, one line each; long-term illnesses are in `docs/LATER.md`.

| ✓ | Method | Legacy path | الجديد | مين | ✔ / why not |
|---|---|---|---|---|---|
| [x] | GET | `/api/v1/patients/{patientId}/clinical-facts` | `GET /api/v1/patients/{patientId}/allergies` | DOCTOR، NURSE | says `LISTED`, `NONE_KNOWN` or `NOT_RECORDED`: `AllergyIT`; `screens/patients/AllergiesPanel.tsx` |
| [x] | POST | `/api/v1/patients/{patientId}/clinical-facts` | `POST …/allergies` and `POST …/allergies/none-known` | DOCTOR، NURSE | `AllergyIT` |
| ~~[ ]~~ | POST | `/api/v1/patients/{patientId}/clinical-facts/{factId}/confirm` | — | DOCTOR | **not ported (D29)**: what a nurse wrote counts at once, and the line says who wrote it |
| [x] | POST | `/api/v1/patients/{patientId}/clinical-facts/{factId}/deactivate` | `POST /api/v1/allergies/{id}/remove` | DOCTOR, verified (LIC-1) | `AllergyChangeIT` |
| [x] | POST | `/api/v1/patients/{patientId}/clinical-facts/{factId}/supersede` | `POST /api/v1/allergies/{id}/correct` | DOCTOR, verified (LIC-1) | `AllergyChangeIT` |
| [x] | GET | `/api/v1/patients/{patientId}/clinical-facts/history` | the `earlier` part of `GET …/allergies` | DOCTOR، NURSE | one read instead of two: `AllergyChangeIT.aCorrection_replacesTheLine` |
| new | GET | — (part of the old profile) | `GET /api/v1/portal/allergies` | PATIENT | `PortalAllergiesIT`; `screens/portal/PortalAllergies.tsx` |

| Legacy test | # | Here |
|---|---:|---|
| `web/ClinicalFactAppendOnlyIT` | 19 | the 11 on the database's own rules (no change, no delete, a reason, a real replacement, not itself): `V21AllergiesIT`. The 6 on the backfill and `theDroppedColumnsAreGone` go with it: there are no old rows here. `aNonBackfilledEventWithoutProvenance` too. |
| `web/ClinicalFactLifecycleIT` | 13 | correcting, removing, the reasons, once only, a nurse can't: `AllergyChangeIT`. "None known" is never an allergy, and an allergy ends it: `AllergyIT`, `AllergyPictureTest`. Another clinic: both. The 2 on confirming and the 1 on a backfilled actor are dropped. |
| `web/ClinicalFactAuditIT` | 5 | `AllergyIT.eachReadAndChange_isLogged`, `PortalAccessLogIT`. The history has no line of its own, as it is the same read. |
| `web/PatientClinicalDemographicIT` | 9 of 13 | who may write, what stands, another clinic: `AllergyIT`, `AllergyChangeIT`. The 3 on "self-reported" and confirming are dropped (D29). |
| — | | new: linked emergency files (`AllergyLinkedFilesIT`), the same allergy twice, 50 lines at most, two people at once, not in one's own file (`AllergyIT`) |

---

## 5. Staff / facility / licensing

### 5.1 Endpoints

| ✓ | Method | Legacy path | الجديد | مين | Ownership / tenant check — فين بالظبط | Frontend |
|---|---|---|---|---|---|---|
| [ ] | POST | `/api/v1/users/invite` | نفسه | ADMIN | الـ user بيتختم بالـ facility من الـ context؛ الـ grant `clinic_id = TenantContext.get()` (`UserService.invite`) | `staff/AddDoctor.tsx` |
| [x] | GET | `/api/v1/users/{id}` | نفسه | `isAuthenticated()` | `AppUserRepository` tenant-filtered → 404 | — |
| [x] | GET | `/api/v1/clinic/staff` | نفسه | ADMIN | `ClinicStaffService.currentClinicId()` + query بالـ clinic | `staff/StaffRoster.tsx` |
| [x] | GET | `/api/v1/clinic/staff/pending` | نفسه | ADMIN | `findByClinicAndStatusLimited(clinicId, PENDING)` | `staff/StaffRoster.tsx`، `staff/Dashboard.tsx` |
| ~~[ ]~~ | POST | ~~`/api/v1/clinic/staff/{roleId}/approve`~~ | نفسه | ADMIN | `ClinicStaffService.require(roleId, clinicId)` → `findByIdAndClinicId` | `staff/StaffRoster.tsx`  **not ported (D11)** |
| ~~[ ]~~ | POST | ~~`/api/v1/clinic/staff/{roleId}/reject`~~ | نفسه | ADMIN | نفسه | `staff/StaffRoster.tsx`  **not ported (D11)** |
| [x] | POST | `/api/v1/clinic/staff/{roleId}/revoke` | نفسه | ADMIN | نفسه + `requireAnotherAdminRemains` | `staff/StaffRoster.tsx` |
| [x] | GET | `/api/v1/staff/{staffRoleId}/profile` | نفسه | ADMIN، DOCTOR، NURSE، RECEPTIONIST | `StaffProfileService.profile` → `findByIdAndClinicId(id, currentClinicId())` | `staff/StaffProfile.tsx` — ✔ A9 (D25): `GET /api/v1/clinic/staff/people/{personId}`, by person and for administrators only; screen `screens/staff/StaffMemberPage.tsx` |
| [x] | GET | `/api/v1/me/profile` | نفسه | `isAuthenticated()` | الـ person من الـ token (`MyRecordRepository`، native، عبر كل الـ clinics) | `staff/Account.tsx`، `state/session.tsx` — ✔ A9 (D25): this clinic only, with when the password last changed and whose link did it; screen `screens/staff/MyAccount.tsx` |
| [x] | GET | `/api/v1/me/doctor-credential` | نفسه | DOCTOR | الـ person من الـ token، مفيش id في الـ path | — (مفيش شاشة) ✔ A10 (D27): `GET /api/v1/me/licence`; `LicencePanel.tsx` on My account |
| [x] | PUT | `/api/v1/me/doctor-credential` | نفسه | DOCTOR (+rate limit person 5/h + IP 30/h) | نفسه + row lock | — ✔ A10 (D27): `PUT /api/v1/me/licence` |
| ~~[ ]~~ | GET | ~~`/api/v1/governorates`~~ | نفسه | DOCTOR | reference data | — **not ported (D27)**: only the old licence form asked for a governorate |
| [x] | GET | `/api/v1/platform/facilities` | نفسه | PLATFORM_ADMIN | مفيش tenant (platform realm) | `platform/PlatformConsole.tsx` |
| [x] | POST | `/api/v1/platform/facilities/{id}/verify` | نفسه | PLATFORM_ADMIN | | `platform/PlatformConsole.tsx` |
| [x] | POST | `/api/v1/platform/facilities/{id}/reject` | نفسه | PLATFORM_ADMIN | | `platform/PlatformConsole.tsx` |
| [x] | POST | `/api/v1/platform/facilities/{id}/suspend` | نفسه | PLATFORM_ADMIN | | `platform/PlatformConsole.tsx` |
| [x] | POST | — (new, D10) | `/api/v1/platform/facilities` | PLATFORM_ADMIN | مفيش tenant؛ الـ rows بتاعة الـ facility الجديدة تحت `TenantScope.bind(facilityId)` | `platform/PlatformConsole.tsx` (A1: backend only) |
| [x] | GET | `/api/v1/platform/doctor-credentials` | نفسه | PLATFORM_ADMIN | | — ✔ A10 (D27): `GET /api/v1/platform/doctors`; `PlatformDoctors.tsx` |
| [x] | GET | `/api/v1/platform/doctor-credentials/{id}` | نفسه | PLATFORM_ADMIN | | — ✔ A10 (D27): `GET /api/v1/platform/doctors/{id}`; `DoctorReview.tsx` |
| [x] | POST | `/api/v1/platform/doctor-credentials/{id}/verify` | نفسه | PLATFORM_ADMIN | row lock | — ✔ A10 (D27): `POST /api/v1/platform/doctors/{id}/verify`, with two checks |
| [x] | POST | `/api/v1/platform/doctor-credentials/{id}/reject` | نفسه | PLATFORM_ADMIN | | — ✔ A10 (D27): `POST /api/v1/platform/doctors/{id}/reject` |
| [x] | POST | `/api/v1/platform/doctor-credentials/{id}/revoke` | نفسه | PLATFORM_ADMIN | | — ✔ A10 (D27): `POST /api/v1/platform/doctors/{id}/withdraw` |
| ~~[ ]~~ | POST | `/api/v1/platform/doctor-credentials/{id}/release-card` | نفسه | PLATFORM_ADMIN | | — **not ported (D27)**: a number is never held |
| ~~[ ]~~ | POST | `/api/v1/platform/doctor-credentials/{id}/flags/{flagId}/resolve` | نفسه | PLATFORM_ADMIN | الـ flag لازم يبقى تبع الـ credential | — **not ported (D27)**: no flags; the page lists the same number elsewhere |
| ~~[ ]~~ | POST | `/api/v1/platform/doctor-credentials/{id}/reveal-card` | نفسه | PLATFORM_ADMIN (+rate limit reveal) | audit قبل الرد | — **not ported (D27)**: the operator sees the number |

برّه الـ scope: `POST /api/v1/staff/signup`، `POST /api/v1/auth/register-facility`، `POST /api/v1/documents/id`، `POST /api/v1/documents/id/{id}/review`.

### 5.2 Business rules / invariants

| ✓ | # | Rule | Class#method | Test | |
|---|---|---|---|---|---|
| [ ] | STF-R1 | Invite: user inactive + grant **PENDING** + token؛ مفيش ID document؛ email unique per facility | `UserService.invite` | `AuthIT.invite_thenAccept…`، `AuthIT.doctorCallingAdminOnlyInvite_isForbidden` | ✅ |
| [ ] | STF-R2 | DOCTOR لازم specialty (API + DB `ck_staff_role_doctor_specialty`) | `StaffRoleRequirements.check` | `StaffJoinFlowIT.doctorSignup_withoutSpecialty_isRejectedByTheApiAndByTheDatabase` | ✅ |
| [x] | STF-R3 | Grant واحد PENDING وواحد ACTIVE بالكتير لكل (person, clinic, staff_type) | `ux_staff_role_pending`، `ux_staff_role_active` | `StaffJoinFlowIT.signup_aSecondRequestForTheSameRole_isDroppedServerSide` | ✅ — ✔ A1: `V2FacilityStaffIT.secondActive/PendingGrantForSameRoleIsRejected` |
| ~~[ ]~~ | ~~STF-R4~~ | Approve/reject على PENDING بس؛ approve بنوع تاني بيتسجل جنب الـ requested | `ClinicStaffService.approve/reject` | `StaffJoinFlowIT.approval_*` (2)، `rejectedRole_authorizesNothing_andStoresTheReason` | ✅  — **not ported (D11)** |
| [x] | STF-R5 | Revoke على ACTIVE بس؛ **آخر ACTIVE ADMIN مايتسحبش** | `ClinicStaffService.revoke/requireAnotherAdminRemains` | `StaffJoinFlowIT.revokingOrRetypingTheLastActiveAdmin_isRejected` | ✅ — ✔ A1: facility row lock + conditional UPDATE; `ClinicStaffRevokeConcurrencyIT` — ✔ #5: `POST /clinic/staff/people/{personId}/remove` removes a whole person in one transaction (every ACTIVE grant, PENDING grants and the open invite), last-admin checked for the person, a grant changed meanwhile rolls it all back: `ClinicStaffIT.removePerson_*`, `ClinicStaffRemovePersonConcurrencyIT`, `ClinicStaffRemovePersonRollbackIT` |
| [ ] | STF-R6 | approve/reject/revoke بيتعملهم audit بالـ grant بتاع الـ admin اللي عمل | `AccessLogWriter.recordStaffAction` | `StaffJoinFlowIT.approval_makesTheRoleActive_andIsAuditedAgainstTheActingAdminGrant` | ✅ |
| [x] | STF-R7 | الـ revocation مش معتمدة على الـ email (notification بعد الـ commit) | `ClinicStaffService.decline` + `NotificationDispatcher.afterCommit` | `NotificationDispatcherTest` (5) | ✅ — ✔ A1: `NotificationDispatcherTest` (5), `ClinicStaffIT.revoke_survivesAFailingEmail` |
| [x] | STF-R8 | Staff profile: من غير visits الموظف كـ patient، ومن غير diagnosis/notes لقارئ مش doctor | `StaffProfileService.profile` | `StaffJoinFlowIT.staffProfile_*` (2) | ✅ — ✔ A9: a count of visits and the last date, no patient and nothing clinical: `StaffMemberIT` |
| [x] | STF-R9 | `/me/profile` بيرجّع person الـ caller بس | `MeProfileService.myProfile` | `StaffJoinFlowIT.meProfile_servesOnlyTheCallersOwnPerson` | ✅ — ✔ A9: `MyAccountIT` |
| [x] | STF-R10 | Queue الـ approval مايعديش بين clinics | `ClinicStaffService.pending` | `StaffJoinFlowIT.theApprovalQueue_neverCrossesClinics` | ✅ — ✔ A1: `ClinicStaffIT.pending_listsUnacceptedInvites` |
| [x] | STF-R11 | Facility بتبدأ PENDING؛ verify/reject/suspend = platform admin بس؛ reject محتاج reason (API + `ck_facility_rejection_reason`)؛ كل قرار = row واحد في `platform_admin_audit_log` | `PlatformAdminService.verify/reject/suspend`، `PlatformAdminAuditWriter` | `FacilityVerificationGateIT` (verify/reject/suspend، 4) | ✅ — ✔ A1: conditional UPDATE + audit in one tx; `PlatformFacilityDecisionIT` — ✔ licence checks: verify from PENDING needs `checks` LICENCE+PHONE+ADDRESS (else `400 VERIFICATION_CHECKS_REQUIRED`)، recorded as the audit reason `checks:LICENCE,PHONE,ADDRESS`؛ no licence or phone = `422 FACILITY_DETAILS_INCOMPLETE`؛ reinstate بدون checks; onboard needs licence + phone، licence مكرر لـ clinic حية = `409 FACILITY_LICENSE_EXISTS` (`ux_facility_license_key_live`, V8): `PlatformFacilityDecisionIT`, `FacilityOnboardingIT`, `V8FacilityLicenceKeyIT` |
| [ ] | STF-R12 | Platform login: lockout + rate limit + audit `LOGIN_SUCCEEDED/LOGIN_FAILED` | `PlatformAdminService.login` | `PlatformAdminLoginIT` (4)، `PlatformAdminLoginDefencesTest` (5) | ✅ |
| [x] | STF-R13 | **Doctor-credential gate (PR #117) — من غير grace period:** DOCTOR بيكتب visit (create/amend) بس لو الـ syndicate card بتاعه **VERIFIED** من الـ platform؛ غير كده `403 DOCTOR_NOT_VERIFIED`. القراية مش gated | `DoctorCredentialGate.requireVerifiedDoctor/mayActAsDoctor` ← `VisitService.create/amend` | `DoctorCredentialGateTest.anUnverifiedDoctorWithNoOtherRoleIsRefused_whateverTheStatus`، `DoctorCredentialGateIT.anUnverifiedDoctorCannotWriteAnyClinicalRecord_butCanStillRead/onceThePlatformVerifiesTheCard_theSameDoctorWrites/aRevokedCardStopsWritingAgain` | 🔀 **يتشال:** `inGrace`، `start-date`، `grace-until`، `DoctorCredentialGateGraceIT` (2)، و 3 tests في `DoctorCredentialGateTest` (`grace*`، `doctorsWhoJoinAfterTheStart…`، `aHalfSetOrBackwards…`). **قرار:** الـ `enabled` switch يفضل؟ (dev بيقفله والـ test suite القديم معتمد عليه) — ✔ A10: D27: `DoctorGate.requireVerified`, also on portal links, links between files and a doctor's reply; no grace period, no `enabled` switch. `DoctorGateIT` (20) |
| [x] | STF-R14 | Gate على endpoint بيقبل أكتر من role: لو الـ caller عنده role تاني مسموح، بيتصرف بيه؛ الصفة بتتسجل في `visit_review_response.responded_as` (V48) | `DoctorCredentialGate.capacityFor` ← `VisitDisputeService.respond` | `DoctorCredentialGateTest.anUnverifiedDoctorWhoAlsoHoldsAnAcceptedRole_actsInThatRole`، `DoctorCredentialGateIT.aFounderWhoIsAdminAndAnUnverifiedDoctor_answersADisputeAsAdmin_andTheRecordSaysSo` | ✅ (PR #117) — ✔ A10: someone who is also an administrator answers a report as one. `DoctorGateIT.someoneWhoIsBoth_answersAsAnAdministrator_untilTheirLicenceIsVerified` |
| [x] | STF-R15 | token من غير `person_id` عمره ما بيبقى doctor | `DoctorCredentialGate.mayActAsDoctor` | `DoctorCredentialGateTest.aTokenWithNoPersonIsNeverADoctor` | ✅ (PR #117) — ✔ A10: changed: the check is by login, and only for an active doctor role at the clinic. `DoctorGateIT.aRevokedDoctor_isStillToldThat`, `MyLicenceIT.aRevokedDoctor_is403` |
| [x] | STF-R16 | الـ credential دايماً بتاع الـ caller (person من الـ token)، مفيش id في الـ path | `DoctorCredentialService` | `DoctorCredentialSelfServiceIT` (16) | ✅ — ✔ A10: `MyLicenceController`; each clinic's login is checked by itself. `MyLicenceIT` (28), `DoctorGateIT.aDoctorAtTwoClinics_isCheckedAtEach` |
| [x] | STF-R17 | أي collision (رقم قومي لـ person تاني، أو كارنيه person تاني في نفس الفرع) = نفس رد PENDING للـ caller + flag في `doctor_credential_review_flag` | `DoctorCredentialService` | `DoctorCredentialSelfServiceIT`، `DoctorCredentialSchemaIT` | ✅ — ✔ A10: changed: no national ID is asked for, and a number used elsewhere is not a conflict: the doctor sees nothing, and the operator sees every other login with it (LIC-11). `PlatformDoctorIT.theSameNumberElsewhere_isShown` |
| [x] | STF-R18 | الكارنيه: AES-GCM (`card_number_enc`) + hint 3 أرقام + fingerprint (HMAC hex 64)؛ الـ triple كله أو ولا حاجة؛ unique (branch, fingerprint)؛ أرقام عربية-هندية بتتطبّع | `SyndicateCardCipher`، `ck_doctor_credential_card_triple`، `ux_doctor_credential_card` | `SyndicateCardCipherTest` (9)، `DoctorCredentialSchemaIT` (25) | ✅ — ✔ A10: changed: the number is stored readable, like a clinic's licence number, and never logged; Arabic digits are still normalized. `MyLicenceIT.arabicAndPersianDigits_areStoredAsAscii`, `V19DoctorLicenceIT` |
| [x] | STF-R19 | Status = derived من الـ events (SUBMITTED/RESUBMITTED/VERIFIED/REJECTED/REVOKED)؛ قرار واحد لكل submission؛ revocation واحدة لكل verification؛ events append-only (trigger) | `DoctorCredentialStatusReader`، triggers V42 | `DoctorCredentialSchemaIT`، `DoctorCredentialStatusTest` (2) | ✅ — ✔ A10: changed: a state on each request (`doctor_licence`) and every decision in the append-only `platform_admin_audit_log`; one open request per login. `V19DoctorLicenceIT`, `PlatformDoctorIT.twoOperatorsAtOnce_oneDecides` |
| ~~[ ]~~ | STF-R20 | REJECTED بيحرر الكارنيه تلقائياً؛ REVOKED يفضل محجوز لحد `release-card` صريح بـ reason + audit | `DoctorCredentialReviewService` | `PlatformDoctorCredentialReviewIT` (10) | ✅ — **dropped (D27):** a number is never held, so there is nothing to release |
| ~~[ ]~~ | STF-R21 | Reveal-card: rate limit + audit `REVEAL_CARD` قبل الرد؛ الـ list والتفاصيل masked | `DoctorCredentialReviewService`، `doctor_credential_audit_log` | `PlatformDoctorCredentialReviewIT` | ✅ — **dropped (D27):** the number isn't hidden from the operator, who has to compare it with the card |
| [x] | STF-R22 | الـ clinic بتشوف status الكارنيه بس، عمرها ما بتشوف الرقم (D-R11) | `ClinicStaffService.pending` (`credentialStatuses`) | `StaffJoinFlowIT.pendingQueue_showsTheMaskedNationalIdAndALinkToTheDocument` | ✅ — ✔ A10: `GET /clinic/staff/people/{personId}` has `licence_status` only. `StaffMemberIT` |
| [x] | STF-R23 | Doctor-credential submit rate limit: per **person** (مش per login) 5/h + IP 30/h | `RateLimitFilter.filterWithPersonKey` | `DoctorCredentialRateLimitIT` (2) | ✅ — ✔ A10: 5 an hour for each login, refused when the limiter can't be reached; no limit by address. `MyLicenceIT.theSixthInAnHour_is429` |
| [ ] | STF-R24 | `facility_license`: append-only (trigger)، renewal = row جديد بـ `supersedes_license_id` | triggers V30 | `FacilityLicenseAppendOnlyIT` (10) | ⚠️ **مفيش service ولا controller** — schema + entity + repo بس |
| [x] | STF-R25 | List caps (500) بتفشل بصوت عالي لو اتعدّت | `ListCap.enforce` | `ListCapTest` (3) | ✅ — ✔ A1: `ListCapTest` (3) |

### 5.3 Tests

| Class | # | النوع |
|---|---:|---|
| `web/StaffJoinFlowIT` | 21 | TC (جزء منه `/staff/signup` — برّه الـ scope) |
| `repository/DoctorCredentialSchemaIT` | 25 | TC |
| `web/DoctorCredentialSelfServiceIT` | 16 | TC |
| `web/DoctorCredentialRateLimitIT` | 2 | TC |
| `web/PlatformDoctorCredentialReviewIT` | 10 | TC |
| `domain/DoctorCredentialStatusTest` | 2 | unit |
| `security/SyndicateCardCipherTest` | 9 | unit |
| `web/FacilityLicenseAppendOnlyIT` | 10 | TC |
| `journey/FacilityLifecycleJourneyIT` | 4 | TC |
| `service/FacilitySearchServiceTest` | 5 | unit |
| `service/ListCapTest` | 3 | unit |
| **PR #117:** `service/DoctorCredentialGateTest` | 10 | unit (7 يتنقلوا، 3 grace يتشالوا) |
| **PR #117:** `web/DoctorCredentialGateIT` | 8 | TC |
| **PR #117:** `web/DoctorCredentialGateGraceIT` | 4 | TC — **يتشال كله** |

### 5.4 Schema

```
facility
  id PK · type varchar(20) NN CHECK IN ('CLINIC','HOSPITAL','LAB','RADIOLOGY_CENTER')   ← LAB/RADIOLOGY برّه الـ scope
  name varchar(200) NN · address varchar(500) · lat/lng double · phone varchar(30)
  license_number varchar(100) · timezone varchar(64) · created_at NN
  verification_status varchar(20) NN default 'PENDING' CHECK IN ('PENDING','VERIFIED','REJECTED','SUSPENDED')
  verified_at timestamptz · verified_by bigint FK platform_admin · rejection_reason text
  CHECK status <> 'REJECTED' OR rejection_reason IS NOT NULL
  idx: (verification_status)

facility_license                 (append-only: trg no_update/no_delete)
  id PK · facility_id NN FK · license_number varchar(100) NN CHECK btrim<>''
  issued_at NN · expires_at NN CHECK expires_at > issued_at · renewed_at
  status varchar(20) NN CHECK IN ('ACTIVE','REVOKED') · revoked_reason (لازم لو REVOKED)
  supersedes_license_id FK self (≠ id؛ وهو و renewed_at الاتنين أو ولا واحد)
  recorded_by FK platform_admin · recorded_at NN
  idx: (facility_id, expires_at DESC) · (supersedes_license_id) WHERE NOT NULL

department
  id PK · facility_id NN FK · name varchar(200) NN

app_user
  id PK · facility_id NN FK · department_id FK department · person_id FK person
  full_name varchar(200) NN · email varchar(255) NN · password_hash varchar(100) NN
  role varchar(20) NN CHECK IN (ADMIN,DOCTOR,NURSE,RECEPTIONIST,LAB_TECHNICIAN,RADIOLOGIST,BILLING_OFFICER)  ← legacy single role؛ الصلاحيات الفعلية من staff_role
  specialty varchar(100) · license_number varchar(100) · active bool NN default true · created_at NN
  UNIQUE (facility_id, email) · idx (person_id)

staff_role
  id PK · person_id NN FK · clinic_id NN FK facility · app_user_id FK app_user
  staff_type varchar(20) NN · requested_staff_type varchar(20)   (نفس الـ 7 قيم)
  status varchar(20) NN default 'PENDING' CHECK IN ('PENDING','ACTIVE','REJECTED')
  specialty varchar(100) · job_title varchar(100) · rejected_reason text
  syndicate_number varchar(50)                  ← V44 وقف الكتابة فيه؛ PR-5 هيشيله
  id_document_id FK id_document                 ← برّه الـ scope
  approved_by_staff_role_id FK self · approved_at · created_at NN
  CHECK staff_type <> 'DOCTOR' OR specialty NOT NULL · CHECK status <> 'REJECTED' OR rejected_reason NOT NULL
  UNIQUE (person_id, clinic_id, staff_type) WHERE status='ACTIVE' · … WHERE status='PENDING'
  idx: (clinic_id, status) · (person_id) · (app_user_id) WHERE NOT NULL

governorate                      (seed: 27 صف في V42)
  code varchar(10) PK CHECK ~ '^[0-9A-Z]{2,10}$' · name_ar NN · name_en NN · active bool NN default true

doctor_credential                (trg guard: no DELETE، person_id/id مايتغيروش)
  id PK · person_id NN UNIQUE FK person
  card_number_enc bytea · card_number_hint varchar(3) · card_fingerprint varchar(64) ~ '^[0-9a-f]{64}$'
    (التلاتة مع بعض أو ولا واحد)
  syndicate_branch_code varchar(10) NN FK governorate · valid_until date · created_at · updated_at
  UNIQUE (syndicate_branch_code, card_fingerprint) WHERE card_fingerprint NOT NULL

doctor_credential_event          (append-only + trg_dce_check_subject)
  id PK · credential_id NN FK · event_type CHECK IN (SUBMITTED,RESUBMITTED,VERIFIED,REJECTED,REVOKED)
  subject_event_id FK self · card_fingerprint · card_number_hint · syndicate_branch_code FK · valid_until
  actor_person_id FK person · platform_admin_id FK · reason · occurred_at NN
  CHECKs: submission shape / decision shape / reason لـ REJECTED+REVOKED
  UNIQUE: واحد SUBMITTED لكل credential · قرار واحد لكل submission · revocation واحدة لكل verification
  idx: (credential_id, id)

doctor_credential_review_flag    (append-only + check trigger)
  id PK · credential_id NN FK · submission_event_id NN FK · kind CHECK IN ('NATIONAL_ID_CONFLICT','CARD_CONFLICT')
  conflicting_person_id NN FK person · created_at · UNIQUE (submission_event_id, kind)

doctor_credential_flag_resolution  (append-only)
  id PK · flag_id NN UNIQUE FK · outcome CHECK IN ('UPHELD','DISMISSED') · reason NN btrim<>'' · platform_admin_id NN FK · resolved_at

doctor_credential_audit_log      (append-only)
  id PK · credential_id NN FK · platform_admin_id NN FK
  action CHECK IN (VERIFY,REJECT,REVOKE,RELEASE_CARD,RESOLVE_FLAG,REVEAL_CARD) · reason (لازم إلا VERIFY)
  flag_id FK · flag_outcome (لازم مع RESOLVE_FLAG بس) · created_at
  idx: (credential_id, id DESC) · (platform_admin_id, id DESC)

platform_admin_audit_log
  id PK · platform_admin_id · facility_id · action CHECK IN (VERIFY,REJECT,SUSPEND,LOGIN_SUCCEEDED,LOGIN_FAILED)
  reason · created_at · CHECK: القرارات لازم admin+facility؛ LOGIN_SUCCEEDED لازم admin
  idx: (facility_id, created_at DESC)
```

### 5.5 External dependencies
Email (`EmailNotifier.notifyStaffRoleApproved/Rejected` — stub). مفيش storage للـ doctor credential (مفيش صورة كارنيه).

### 5.6 ADR-002 gaps
- [x] **seeder race** (A1: `INSERT … ON CONFLICT (email) DO NOTHING`, no email in logs; `PlatformAdminSeederIT`) — `PlatformAdminSeeder` (§1.6).
- [ ] **local disk storage** — مش مستخدم في الـ in-scope نفسه، بس `ClinicStaffService.pending` بيقرا `IdDocumentRepository`، و `staff_role.id_document_id` FK على `id_document` (اللي صورها على `LocalEncryptedIdDocumentStorage`). لو شيلنا الـ ID documents، الـ dependency دي تتشال.

### 5.7 Frontend
`staff/AddDoctor.tsx` (invite؛ PR #120 بيضيف عرض الـ link)، `staff/StaffRoster.tsx` (roster/pending/approve/reject/revoke)، `staff/Dashboard.tsx` (pending count)، `staff/StaffProfile.tsx` (✔ A9: `StaffMemberPage.tsx`, D25)، `staff/Account.tsx` + `state/session.tsx` (`/me/profile`) (✔ A9: `MyAccount.tsx`)، `platform/PlatformConsole.tsx` (facilities). **مفيش أي شاشة** لـ `/me/doctor-credential` ولا `/platform/doctor-credentials/**` ولا `/governorates`.

---

## 6. Audit / access_log

### 6.1 Endpoints

| ✓ | Method | Legacy path | الجديد | مين | Ownership / tenant check | Frontend |
|---|---|---|---|---|---|---|
| [x] | GET | `/api/v1/patients/{id}/access-log` | نفسه | ADMIN | `AccessLogService.findForPatient` → `patients.existsById` (tenant) → 404 | — (`patients.accessLog` معرّفة في `api/patients.ts` بس مفيش شاشة بتناديها) — ✔ A3: `AccessLogReader` (keyset cursor), `AccessLogCursorTest` (4) — ✔ A9: moved to `GET /api/v1/clinic/access-log?file_no=` (by file number, an optional day, two lists); `ClinicAccessLogIT` (22), page `/staff/access`, `accessLogPage.test.tsx` (47) |
| [x] | GET | `/api/v1/portal/access-log` | نفسه | PATIENT (+rate limit) | الـ links الـ active + `person_id` بتاع الـ account (`PatientAccessLogService.forCurrentPatient`) | `portal/PortalAccessLog.tsx` — not in A3/A4: patient portal (A7) — ✔ A9: `PortalAccessLogService`, `PortalAccessLogIT` (17), `PortalCursorCipherTest` (5), `accessLog.test.tsx` (16). Active links and the emergency files linked to them only, never `person_id`, which would name clinics that aren't linked |

### 6.2 Business rules / invariants

| ✓ | # | Rule | Class#method | Test | |
|---|---|---|---|---|---|
| [x] | AUD-R1 | كل service method عليها `@AuditPatientAccess` بتكتب row بعد ما ترجع بنجاح (SpEL للـ patient ids من الـ args أو الـ result) | `PatientAccessAuditAspect` (`@AfterReturning`) | `PatientAccessAuditAspectTest` (12) | ✅ — ✔ A3: the aspect runs inside the service transaction; `PatientAccessAuditAspectTest` (8), `AccessLogTransactionIT` (8) |
| [x] | AUD-R2 | Method رمت exception = مفيش audit row | `PatientAccessAuditAspect` | `PatientAccessAuditAspectTest` | ✅ — ملاحظة: يعني **مفيش أثر لمحاولات الوصول الفاشلة** (`HOW-IT-WORKS.md` §9 #4) — ✔ A3: `anExceptionInTheMethod_writesNoRow`, `exceptionLeavesNoRow`, `refusedRegistration_writesNoRow`; but a 409 that shows an existing patient logs that patient as `SEARCH_RESULT_SHOWN` (`refusedAs*_logs*AsShown`) |
| [x] | AUD-R3 | الـ audit write في `REQUIRES_NEW` | `AccessLogWriter.record*` | `AccessLogWriterTest` (2) | ⚠️ ترتيب الـ commit مع الـ outer tx مش متيست (شوف Unknowns) — ✔ A3: changed (Unknown #19): the row shares the action's transaction and commits or rolls back with it (`rowCommitsWithTheAction`, `rowRollsBackWithTheAction`, `failedAuditWriteFailsTheAction`) |
| [x] | AUD-R4 | Search result = row لكل patient ظهر (مش row واحد للـ list) | `PatientService.search` (`#result.items().![id()]`) | `PatientServiceTest` | ✅ — ✔ A3: `search_writesOneRowPerResult`, `search_takesOneIdPerItemShown` |
| [x] | AUD-R5 | `access_log` append-only: trigger بيرفض UPDATE/DELETE | `carepath_reject_access_log_mutation` (V29) | `AccessLogAppendOnlyIT` (4)، `AppendOnlyNegativeControlIT` (1) | ✅ — ✔ A3: V7 trigger + no UPDATE/DELETE grant; `V7PatientsAccessLogIT.accessLog_reject*`, `appRole_cannotUpdateOrDeleteAccessLog` |
| [x] | AUD-R6 | Portal actions بـ `actor_type='PATIENT'` + `patient_account_id`، وبيختم الـ facility صريح (مفيش tenant) | `AccessLogWriter.recordPatientAccess` | `PatientPortalIT.portalRead_writesAPatientActorAuditRow` | ✅ — ✔ A7 PR 2: `AccessLogTransactionIT.aPatientRow_carriesTheAccountAndEachFilesClinic`, and the clinic's log marks them (`PatientAccessLogIT.accessLog_marksThePatientsOwnReads_andShowsOnlyThisClinics`) |
| [x] | AUD-R7 | `actor_staff_types` display-only، مش للـ authz | `AccessLog` | `ActorStaffTypesIsDisplayOnlyTest` (3) | ✅ — ✔ A3: `ActorStaffTypesIsDisplayOnlyTest` (allow-list includes the reader) |
| [x] | AUD-R8 | Patient access log: keyset cursor (opaque)، size 1–100 (default 25)، `to ≥ from`، و actions معينة مستبعدة | `PatientAccessLogService.forCurrentPatient`، `AccessLogCursor`، `KeysetCursor` | `PatientAccessLogIT` (16)، `KeysetCursorTest` (6) | ✅ — A3 has the admin read only: opaque keyset cursor, size 1–100 (default 25); the patient's own log, from/to and excluded actions come with the portal (A7) — ✔ A9: same sizes, and the same cursor, encrypted (`PortalCursorCipher`). Actions go out as six groups (`PatientActivity`), so a hidden visit can't be told from reading the history; searches and the patient's own actions are left out (D22). No from/to: the page has no date filter |
| [—] | AUD-R9 | Reveal بيتعمله audit **قبل** الرد (عكس الباقي) | `RevealIdentityService` | `RevealIdentityServiceTest` | ✅ — not ported (D17): no reveal |
| [ ] | AUD-R10 | Staff actions (approve/reject/revoke) بـ `staff_role_id` + `subject_staff_role_id` | `AccessLogWriter.recordStaffAction` | `StaffJoinFlowIT.approval_…Audited…` | ✅ — not in A3/A4: staff approve/revoke still writes no row (STF-R6, A0 carry) |
| [x] | AUD-R11 | قراية الـ admin للـ access log نفسها **مش** بتتعمل audit | `AccessLogService.findForPatient` (مفيش annotation) | — | ⚠️ — ✔ A3: unchanged: the admin's read is not audited — ✔ A9: the page says so |

### 6.3 Tests

| Class | # | النوع |
|---|---:|---|
| `audit/AccessLogWriterTest` | 2 | unit |
| `audit/PatientAccessAuditAspectTest` | 12 | unit |
| `audit/ActorStaffTypesIsDisplayOnlyTest` | 3 | unit |
| `web/AccessLogAppendOnlyIT` | 4 | TC |
| `web/AppendOnlyNegativeControlIT` | 1 | TC |
| `web/PatientAccessLogIT` | 16 | TC |
| `journey/DataSubjectRightsJourneyIT` | 5 | TC |
| `service/KeysetCursorTest` | 6 | unit |
| `web/PaginationTest` | 4 | unit |

### 6.4 Schema

```
access_log                       (append-only: trg no_update/no_delete)
  id bigserial PK · facility_id bigint NN        ← مفيش ولا FK على الجدول ده
  actor_type varchar(10) NN default 'STAFF' CHECK IN ('STAFF','PATIENT')
  user_id bigint · staff_role_id bigint · subject_staff_role_id bigint · actor_staff_types varchar(120)
  patient_account_id bigint · patient_id bigint · person_id bigint
  action varchar(100) NN · "timestamp" timestamptz NN default now()
  via_guardianship_id uuid                        ← guardian access (برّه الـ scope)
  idx: (patient_id, timestamp DESC, id DESC) · (person_id, timestamp DESC, id DESC) WHERE person_id NOT NULL
       (via_guardianship_id) WHERE NOT NULL
```
`AuditAction` enum فيه 54 قيمة؛ الـ in-scope منهم: `VIEW_PROFILE, VIEW_HISTORY, SEARCH_RESULT_SHOWN, CREATE_VISIT, AMEND_VISIT, VOID_VISIT, REGISTER_PATIENT, UPDATE_PATIENT, APPROVE/REJECT/REVOKE_STAFF_ROLE, LINK/UNLINK_PATIENT_ACCOUNT, PORTAL_VIEW_FACILITIES/VISIT/HISTORY, PORTAL_EXPORT_HISTORY, PORTAL_VIEW_ACCESS_LOG, PATIENT_REVIEW_CONFIRMED/DISPUTED, CLINIC_RESPONDED_TO_DISPUTE, DISPUTE_LIST_VIEWED, REVEAL_IDENTITY`.

### 6.5 External dependencies
مفيش.

### 6.6 ADR-002 gaps
مفيش من الجدول.

### 6.7 Frontend
`portal/PortalAccessLog.tsx` (+ `PortalAccessLog.test.tsx`). الـ admin access log مالوش شاشة. — ✔ A9: the patient's page is at `/portal/access`; the administrator's page is at `/staff/access`.

---

## 7. Visits (record / amend / void)

### 7.1 Endpoints

| ✓ | Method | Legacy path | الجديد | مين | Ownership / tenant check — فين بالظبط | Frontend |
|---|---|---|---|---|---|---|
| [x] | POST | `/api/v1/patients/{patientId}/visits` | نفسه | DOCTOR (+gate PR #117) | `VisitService.requirePatient` → `PatientRepository.findById` (tenant) → 404؛ الـ doctor من الـ JWT (`currentDoctor`) | `staff/LogVisit.tsx`، `work/VisitWorkspace.tsx`؛ v1: `VisitRecordIT`; screen `RecordVisitDialog.tsx` |
| [x] | GET | `/api/v1/patients/{patientId}/visits` | نفسه | DOCTOR | `requirePatient` (tenant) + `VisitRepository.findVisitHistory` (tenant) | `staff/PatientProfile.tsx` → `TimelineTab.tsx`، `staff/PrintSummary.tsx`، `work/VisitWorkspace.tsx`؛ v1: `VisitHistoryIT`; screens `VisitsPanel.tsx` and, for printing one visit, `VisitPrintPage.tsx` (A9, `visitPrint.test.tsx`) |
| [x] | POST | `/api/v1/visits/{id}/amend` | نفسه | DOCTOR (+gate PR #117) | `VisitRepository.findById` (tenant) → 404 | **مفيش شاشة** (`visits.amend` معرّفة ومش مستخدمة)؛ v1: `VisitAmendIT`; screen `CorrectVisitDialog.tsx` |
| [x] | POST | `/api/v1/visits/{id}/void` | نفسه | ADMIN | `VisitRepository.findById` (tenant) | `work/Worklists.tsx` بس (**worklists برّه الـ scope**)؛ v1: `VisitVoidIT`; API only, screen in A6 |

### 7.2 Business rules / invariants

| ✓ | # | Rule | Class#method | Test | |
|---|---|---|---|---|---|
| [x] | VIS-R1 | Visits **append-only**: trigger بيرفض أي UPDATE/DELETE على `visit` و `voided_visit`، والـ entity `@Immutable` (mutation + flush = مفيش UPDATE) | `carepath_reject_visit_mutation` (V3)، `Visit` | `VisitAppendOnlyIT.rawSqlUpdateOfAVisit_failsAtTheDatabase/rawSqlDeleteOfAVisit…/mutatingAManagedVisitAndFlushing_emitsNoUpdate` | ✅ — v1: `V11VisitsIT.updateOfAVisit_failsAtTheDatabase/deleteOfAVisit…/updateOfAVoid…/deleteOfAVoid…`، `VisitRecordIT.managedVisit_mutatedAndFlushed_emitsNoUpdate` |
| [x] | VIS-R2 | `carepath_app` مالوش UPDATE privilege (طبقة تانية غير الـ trigger) | V3 `REVOKE` | `VisitAppendOnlyIT.applicationRole_isDeniedUpdatePrivilege_independentlyOfTheTrigger` | ✅ (بس مش مستخدم في أي deployment — §3.4) — v1: `V11VisitsIT.appRole_canOnlyReadAndInsert`، `AppRoleGrantsIT` |
| [x] | VIS-R3 | Record: الـ doctor من الـ JWT، الـ department من الـ doctor، والـ specialty بتتعمل snapshot وقت الكتابة | `VisitService.create` | `VisitServiceTest.create_stampsDoctorFromJwt…`، `VisitAppendOnlyIT.record_snapshotsTheSpecialtyAtWriteTime…` | ✅ — v1: `VisitRecordIT.record_returns201_stampsDoctorAndSnapshotsSpecialty/record_takesTheDepartmentFromTheDoctor/record_afterTheDoctorGrantIsRevoked_is403_DOCTOR_GRANT_REQUIRED` (الـ specialty من `staff_role` الـ ACTIVE) |
| [x] | VIS-R4 | Patient في facility تانية = 404، ومفيش write | `VisitService.requirePatient` | `VisitServiceTest.create_forAPatientNotInThisFacility…`، `VisitAppendOnlyIT.record_forAPatientInAnotherFacility_isRejected` | ✅ — v1: `VisitRecordIT.record_forAnotherClinicsPatient_is404_andWritesNothing`، `VisitHistoryIT.history_ofAnotherClinicsPatient_is404`، `VisitAmendIT.amend_ofAnotherClinicsVisit_is404`، `VisitVoidIT.void_ofAnotherClinicsVisit_is404` |
| [x] | VIS-R5 | Doctor مايكتبش visit عن نفسه (مقارنة `person_id`)، والـ amend كمان | `VisitService.rejectSelfVisit` | `StaffJoinFlowIT.doctorRecordingAVisitForTheirOwnPerson_is409` | ✅ (الـ amend ⚠️) — v1: `VisitRecordIT.record_aboutTheDoctorsOwnPerson_is409_SELF_VISIT`، `VisitAmendIT.amend_aboutTheDoctorsOwnPerson_is409_SELF_VISIT` (الـ amend اتغطّى) |
| [x] | VIS-R6 | `patient_visible` بيتحدد مرة واحدة وقت الكتابة (null = true) | `VisitService.create` | — | ⚠️ — v1: `VisitRecordIT.record_withNoVisibility_isPatientVisible/record_hiddenFromPatient_storesFalse`، `VisitAmendIT.amend_inheritsTheOriginalsDatetimeAndVisibility` |
| [x] | VIS-R7 | **Amend = row جديد** بـ `amends_visit_id` + `amendment_reason` إجباري؛ الـ original byte-identical ويفضل ظاهر؛ بيورث `visit_datetime` بتاع الـ original | `VisitService.amend` | `VisitServiceTest.amend_appendsANewRow…`، `VisitAppendOnlyIT.amend_createsASecondRow_andLeavesTheOriginalByteIdentical` | ✅ — v1: `VisitAmendIT.amend_appendsANewRow_andLeavesTheOriginalByteIdentical/amend_inheritsTheOriginalsDatetimeAndVisibility`؛ جديد: amend لـ visit voided = `409 VISIT_VOIDED` (`amend_ofAVoidedVisit_is409_VISIT_VOIDED_andWritesNothing`، D18) |
| [x] | VIS-R8 | **Superseded (amended) visit يفضل موجود ومعلّم:** ناحية الـ clinician الـ amendments بتتعشش تحت الـ original (chains بتتفرد، oldest first)؛ amendment هدفه voided يظهر لوحده | `VisitService.nest/collectAmendments` | `VisitServiceTest.findByPatient_nestsAmendmentsUnderTheOriginal`، `PatientReviewDisputeIT.aVoidedDisputedAmendment_alsoStaysVisible_underTheVisitItCorrects` | ✅ clinician / ❌ portal (§8 REV-R9) — v1 clinician: `VisitNestingTest` (4)، `VisitHistoryIT.history_nestsACorrectionUnderItsVisit/voidingAnOriginal_keepsItsCorrectionsVisible`؛ الـ portal: ✔ A7 PR 2 (`PortalVisitsIT.corrections_nestUnderTheirVisit_withTheReason/aCorrectionOfAVoidedVisit_standsAlone_withItsReason`) |
| [x] | VIS-R9 | **Void** = row في `voided_visit` (reason مش فاضي، API + `ck_voided_visit_reason`)، مرة واحدة بس (`ux_voided_visit_visit` → 409)، الـ visit row مابيتلمسش | `VisitService.voidVisit` | `VisitServiceTest.void_*` (3)، `VisitAppendOnlyIT.void_*` (3) | ✅ — v1: `VisitVoidIT` (10)، `V11VisitsIT.aSecondVoid_isRefused/aBlankVoidReason_isRefused` |
| [x] | VIS-R10 | Voided visit بيختفي من الـ history العادية… | `VisitRepository.findVisitHistory/findActiveVisits/findLastVisitDates/existsRecentVisit/findPortalHistory` | `PatientReviewDisputeIT.aVoidedVisitNobodyDisputed_staysHiddenFromClinicalHistory` | ✅ — v1: `VisitHistoryIT.history_leavesOutAVoidedVisit`، `VisitVoidIT.void_thenHistory_leavesTheVisitOut` (الـ portal والـ worklists مش في A5) |
| [x] | VIS-R11 | **…إلا لو disputed: voided-but-disputed يفضل ظاهر للـ clinician بالـ markers الاتنين** (dispute cycle PR 1 = PR #77) | `VisitRepository.findVisitHistory` (`or exists … state='DISPUTED'`)، `VisitService.voidsFor` | `PatientReviewDisputeIT.aVoidedButDisputedVisit_staysVisibleToClinicians_carryingBothMarkers` | ✅ — **→ A6** (dispute مش موجود لسه) — ✔ A6 PR 1: `VisitHistoryIT.aVoidedAndReportedVisit_staysWithBothMarkers/aVoidedAndReportedCorrection_staysUnderItsOriginal` |
| [ ] | VIS-R12 | دعوة الـ review بتتبعت **بعد** الـ commit، ومايقدرش يفشّل الـ write | `VisitService.inviteToReview` → `NotificationDispatcher.afterCommit` | `NotificationDispatcherTest` (5) | ✅ — **مش متنقول** (مفيش email provider؛ دعوة الـ review مع A6/A7) |
| [ ] | VIS-R13 | Visit لمريض مش full capacity (معروف) محتاج companion full-capacity؛ `companion_person_id` و `companion_relationship` مع بعض أو ولا واحد | `VisitService.requireCompanionIfPatientNotFullCapacity`، `ck_visit_companion_both_or_neither` | `GuardianshipIT` (برّه الـ scope) | 🔀 **dependency برّه الـ scope** — قرار — **مش متنقول — D3** (الـ companion مش في الـ Beta) |

**v1 (D18): الـ idempotency layer مش متنقول؛ الشاشة بتقفل زرار الحفظ وقت الطلب (`visits.test.tsx`).** Legacy: Idempotency (`Idempotency-Key`) مفعّل على `POST /patients/*/visits`، `/visits/*/amend`، `/visits/*/void`، `/visits/*/dispute/responses`، `POST /patients` — بـ mode `LOG_ONLY` (default)، key = `(facility_id, idempotency_key)`، retention 48h. `IdempotencyIT` (20)، `RequestHasherTest` (12).

### 7.3 Tests

| Class | # | النوع |
|---|---:|---|
| `web/VisitAppendOnlyIT` | 12 | TC |
| `service/VisitServiceTest` | 9 | unit (PR #117 بيعدّله) |
| `idempotency/IdempotencyIT` | 20 | TC |
| `idempotency/RequestHasherTest` | 12 | unit |

### 7.4 Schema

```
visit                            (append-only: trg no_update/no_delete؛ @Immutable)
  id PK · facility_id NN FK · patient_id NN FK patient · doctor_id NN FK app_user · department_id FK
  visit_datetime timestamptz NN · diagnosis text · notes text · doctor_specialty_snapshot varchar(100)
  amends_visit_id FK self · amendment_reason text · patient_visible bool NN default true · created_at NN
  companion_person_id FK person · companion_relationship varchar(30) CHECK IN (24 قيمة: FATHER … NON_RELATIVE)
  CHECK (companion_person_id IS NULL) = (companion_relationship IS NULL)
  idx: (patient_id, visit_datetime DESC)
  ⚠️ مفيش CHECK إن amendment_reason موجود لما amends_visit_id موجود — الـ API بس
  ⚠️ مفيش index على amends_visit_id

voided_visit                     (append-only)
  id PK · facility_id NN FK · visit_id NN UNIQUE FK visit · voided_by NN FK app_user
  reason text NN CHECK btrim<>'' · created_at NN · idx (facility_id)

idempotency_record
  PK (facility_id, idempotency_key uuid) · facility_id FK · endpoint text NN · request_hash text NN
  state text NN CHECK IN ('IN_PROGRESS','COMPLETED') · response_status int · response_body jsonb
  created_at NN · completed_at (NOT NULL ⇔ COMPLETED؛ COMPLETED ⇒ response_status NOT NULL)
  idx: (created_at)
```

### 7.5 External dependencies
Email (`notifyVisitAwaitingReview` — stub). الـ pending list بيتحسب من الـ visits فمش معتمد عليه.

### 7.6 ADR-002 gaps
- [ ] **ShedLock** — `IdempotencyCleanupService.scheduledCleanup` (`@Scheduled` 03:15) على كل instance (لو الـ idempotency هيتنقل).

### 7.7 Frontend
`staff/LogVisit.tsx`، `staff/VisitLogged.tsx`، `staff/PatientProfile.tsx` + `staff/TimelineTab.tsx` (الـ markers؛ PR #118 بيخلي badge "Disputed by patient" للـ DISPUTED بس + `TimelineTab.test.tsx`)، `staff/PrintSummary.tsx` (✔ A9: `VisitPrintPage.tsx`, D24)، `work/VisitWorkspace.tsx` (بيستخدم clinical facts كمان). **Amend مالوش UI.** **Void في `Worklists.tsx` بس.**

---

## 8. Review / dispute (confirm / dispute / ردود العيادة)

### 8.1 Endpoints

| ✓ | Method | Legacy path | الجديد | مين | Ownership / tenant check — فين بالظبط | Frontend |
|---|---|---|---|---|---|---|
| [x] | POST | `/api/v1/portal/visits/{id}/confirm` | نفسه | PATIENT | `PatientReviewService.requireFullCapacity` ثم `requireReviewableVisit` (الـ links الـ active + patient_visible + مش voided)؛ facility من الـ visit | `portal/PortalVisits.tsx` — ✔ A6 PR 1: `PortalReviewIT.confirm_writesOneReview_andOnePatientRow`; screen `portal/ReviewVisit.tsx` |
| [x] | POST | `/api/v1/portal/visits/{id}/dispute` | نفسه | PATIENT | نفسه | `portal/PortalVisits.tsx` — ✔ A6 PR 1: `PortalReviewIT.dispute_keepsTheReasonAndTheWords_andTheVisitRowIsUnchanged`; screen `portal/ReviewVisit.tsx` |
| [ ] | GET | `/api/v1/portal/reviews/pending` | نفسه | PATIENT | الـ links الـ active | **مفيش شاشة** — **not ported** (D20): the visit list says what waits for a check |
| [ ] | GET | `/api/v1/visits/{id}/dispute` | نفسه | ADMIN، DOCTOR، NURSE، RECEPTIONIST | `VisitRepository.findById` (tenant) | `work/Worklists.tsx` (**برّه الـ scope**) — **not ported** (D20): the report and its answers come with the visit history (`VisitHistoryIT.aReportedVisit_carriesItsReportAndAnswers`) |
| [x] | POST | `/api/v1/visits/{id}/dispute/responses` | نفسه | ADMIN، DOCTOR، NURSE، RECEPTIONIST (+gate PR #117) | `visits.findById` + `reviews.findByVisitId` (الاتنين tenant) → 404 | `work/Worklists.tsx` (**برّه الـ scope**) — ✔ A6 PR 1: **DOCTOR and ADMIN only** (D20), `VisitDisputeIT.aDoctorReplies_andThePatientReadsIt_withoutAName/anAdminReplies_andReadsNoClinicalText/aNurseAndAReceptionist_are403/anotherClinicsReport_is404`; screen `patients/ReplyDialog.tsx`; the administrator's screen → A6 PR 2 |
| [ ] | GET | `/api/v1/clinic/disputes` | نفسه | ADMIN | `VisitReviewRepository.findDisputes` (tenant) | `work/Worklists.tsx` (**برّه الـ scope**) — → A6 PR 2 |

### 8.2 Business rules / invariants

| ✓ | # | Rule | Class#method | Test | |
|---|---|---|---|---|---|
| [x] | REV-R1 | الـ review مش gate على الكتابة | `PatientReviewService` (class doc) | `PatientReviewServiceCapacityTest.theGateTouchesOnlyTheWritePath` | ✅ — ✔ A6 PR 1: reading and correcting never wait for a review (`PortalVisitsIT`, `VisitAmendIT`) |
| [ ] | REV-R2 | **visit_review: منع الـ unsupervised writes لأقل من 21 (PR #75)** — الـ acting account لازم full capacity (≥21 أو RESTORED، مش INTERDICTED، ومش unknown)، وده **قبل** أي قراية → `CapacityRequiredException` | `PatientReviewService.requireFullCapacity` | `PatientReviewServiceCapacityTest` (8) | ✅ unit بس، مفيش IT — **not ported** (D20): patients under 21 are refused at registration (`MINOR_NOT_SUPPORTED_IN_BETA`) |
| [ ] | REV-R3 | الـ check على person الـ account اللي بيتصرف، مش person الـ visit (ولي أمر بالغ مربوط بسجل قاصر يعدّي) | `PatientReviewService.requireFullCapacity` | `PatientReviewServiceCapacityTest.anAdultAccountLinkedToAMinorsRecord_stillPasses` | ✅ — **not ported** (D20): no guardians in Beta |
| [x] | REV-R4 | account مش bound (UNVERIFIED) = نفس 404 لأي visit | `PatientReviewService.currentAccountPerson` | `PortalIdentityBindingIT` | ✅ — ✔ A6 PR 1: `PortalReviewIT.aVisitThePatientCannotSee_is404_withNothingWritten` |
| [x] | REV-R5 | Entitlement قبل الـ conflict: مش بتاعك = 404 بغض النظر موجود أو اتعمله review | `PatientReviewService.append` | `PatientReviewDisputeIT.anUnlinkedAccount_cannotReview_andCannotTellTheVisitExists/aLinkedAccount_cannotReviewSomebodyElsesVisit` | ✅ — ✔ A6 PR 1: `PortalReviewIT.aVisitThePatientCannotSee_is404_withNothingWritten/aReportedAndVoidedVisit_is404_atItsOwnId` |
| [x] | REV-R6 | Review واحد بس لكل visit (`ux_visit_review_visit` → 409) | `PatientReviewService.append` | `PatientReviewDisputeIT.reviewingTheSameVisitTwice_isAConflict` | ✅ — ✔ A6 PR 1: one per version, `PortalReviewIT.aSecondReview_is409_andWritesNothing/twoAtOnce_oneWins`, `V14VisitReviewsIT.aVisitIsReviewedOnce` |
| [x] | REV-R7 | Dispute بـ `OTHER` لازم detail (API + `ck_visit_review_reason`) | `PatientReviewService.dispute` | `PatientReviewDisputeIT.disputingWithOtherAndNoFreeText_isRejected_andNothingIsWritten` | ✅ — ✔ A6 PR 1: `PortalReviewIT.otherWithoutWords_is400`, `V14VisitReviewsIT.otherWithoutWords_isRefused` |
| [x] | REV-R8 | الـ dispute مابيلمسش الـ visit؛ `visit_review` و `visit_review_response` append-only (trigger) | V12 triggers | `PatientReviewDisputeIT.disputing_leavesTheVisitRowByteIdentical/rawUpdateAndDelete*` (2) | ✅ — ✔ A6 PR 1: `PortalReviewIT.dispute_keepsTheReasonAndTheWords_andTheVisitRowIsUnchanged`, `V14VisitReviewsIT.updateAndDelete_failAtTheDatabase/appRole_canOnlyReadAndInsert` |
| [x] | REV-R9 | **Superseded visits مش بتظهر في pending review** | — (`PatientPortalService.pendingReviews` بيطلب على كل row في `findPortalHistory`، والـ original والـ amendment الاتنين فيه) | — | ❌ — ✔ A6 PR 1 (fixed): only the newest version waits, `PortalReviewIT.aCorrectedVisit_canOnlyBeReviewedAtItsNewestVersion/aVisitReviewedBeforeItWasCorrected_answersVisitChanged_andTheCorrectionCanBeReviewed` |
| [x] | REV-R10 | Pending review بيتحسب من الـ visits اللي مالهاش `visit_review`، مش من الـ notifications | `PatientPortalService.pendingReviews` | `PatientReviewDisputeIT.newVisitsToReview_areComputedFromTheVisits_notFromAnyDeliveredNotification` | ✅ — ✔ A6 PR 1: read from the visits themselves, `PortalVisitsIT.aReview_showsUnderTheVersionItBelongsTo_withItsAnswers`, `portal/visits.test.tsx` "the list says what each visit is waiting for" |
| [x] | REV-R11 | Disputed visit: ظاهر كامل للـ clinician بـ marker؛ في الـ portal timeline بيتقفل لـ row واحد بس المحتوى reachable من `GET /portal/visits/{id}` | `VisitService.findByPatient`، `PatientPortalService.withReviews(collapse)` | `PatientReviewDisputeIT.aDisputedVisit_staysFullyVisibleInClinicalHistory…/aDisputedVisit_isCollapsedInThePatientTimeline…` | ✅ — ✔ A6 PR 1: clinician `VisitHistoryIT.aReportedVisit_carriesItsReportAndAnswers`; portal changed: the visit stays open in the list with its report under it (`PortalVisitsIT.aReview_showsUnderTheVersionItBelongsTo_withItsAnswers`) |
| [x] | REV-R12 | Voided disputed visit: يفضل في الـ admin queue بـ void marker، ويختفي من الـ patient timeline | `VisitDisputeService.disputes`، `findPortalHistory` | `PatientReviewDisputeIT.aVoidedDisputedVisit_staysInTheAdministratorsQueue…/voidingADisputedVisit_stillRemovesItFromThePatientTimeline/anUnvoidedDisputeInTheQueue_carriesNoVoidMarker` | ✅ — A6 PR 1, portal changed (D20): the patient keeps a "withdrawn" line without clinical text, `PortalVisitsIT.aReportedAndVoidedVisit_leavesAWithdrawnLine_withoutClinicalText`; PR 2: `ClinicReportIT.aWithdrawnReport_staysUnderAll_marked` |
| [x] | REV-R13 | رد العيادة مابيغيّرش state الـ dispute؛ رد على visit مش disputed = 404؛ الـ admin list مافيهاش diagnosis/notes | `VisitDisputeService.respond/disputes` | `PatientReviewDisputeIT.aClinicResponse_doesNotChangeTheDisputeState/respondingToAVisitNobodyDisputed_isNotFound/anAdministratorReadingTheDisputeList_receivesNoDiagnosisAndNoNotes` | ✅ — A6 PR 1: `VisitDisputeIT.severalReplies_areKeptInOrder/aReplyToAVisitNobodyReported_is404/anAdminReplies_andReadsNoClinicalText`; PR 2: `ClinicReportIT.theList_carriesNoClinicalText` |
| [x] | REV-R14 | Audit: confirm/dispute = row PATIENT واحد؛ respond / قراية الـ list = row STAFF واحد لكل dispute | `@AuditPatientAccess` على `PatientReviewService`/`VisitDisputeService` | `PatientReviewDisputeIT.confirming_/disputing_/respondingToADispute_/readingTheDisputeList_writesExactlyOne…` (4) | ✅ — A6 PR 1: `PortalReviewIT.confirm_writesOneReview_andOnePatientRow`, `VisitDisputeIT.aReply_writesOneAuditRow`; PR 2: `ClinicReportIT.readingTheList_writesOneRowPerPatientShown` (one per patient, not per report) |

### 8.3 Tests

| Class | # | النوع |
|---|---:|---|
| `web/PatientReviewDisputeIT` | 23 | TC |
| `service/PatientReviewServiceCapacityTest` | 8 | unit |
| `notify/NotificationDispatcherTest` | 5 | unit |
| `notify/NotifierReplacementTest` | 3 | ctx |

(+ `DoctorCredentialGateIT.aFounderWhoIsAdminAndAnUnverifiedDoctor_answersADisputeAsAdmin…` في PR #117.)

### 8.4 Schema

```
visit_review                     (append-only)
  id PK · facility_id NN FK · visit_id NN UNIQUE FK visit · person_id NN FK person
  state varchar(20) NN CHECK IN ('CONFIRMED','DISPUTED')
  dispute_reason varchar(40) CHECK IN ('I_DID_NOT_ATTEND','ATTENDED_BUT_CONTENT_WRONG','NOT_THIS_DOCTOR','OTHER')
  dispute_detail text CHECK NULL OR btrim<>''
  CHECK: CONFIRMED ⇒ reason+detail NULL؛ DISPUTED ⇒ reason NOT NULL و (reason<>'OTHER' أو detail مش فاضي)
  created_by_account_id NN FK patient_account · created_at NN
  idx: (facility_id, created_at DESC) · (person_id)

visit_review_response            (append-only)
  id PK · facility_id NN FK · visit_review_id NN FK · responding_staff_id NN FK app_user
  body text NN CHECK btrim<>'' · created_at NN
  responded_as varchar(20) CHECK NULL OR IN ('ADMIN','DOCTOR','NURSE','RECEPTIONIST')   ← V48 (PR #117)؛ في الـ V1 الجديد NOT NULL (مفيش rows قديمة)
  idx: (visit_review_id, created_at) · (facility_id)
```

### 8.5 External dependencies
مفيش (غير الـ email stub في §7).

### 8.6 ADR-002 gaps
مفيش من الجدول.

### 8.7 Frontend
`portal/PortalVisits.tsx` (confirm/dispute + الـ collapsed row)، `portal/PortalVisitDetail.tsx`، `staff/TimelineTab.tsx` (الـ marker؛ PR #118). **قايمة الـ disputes، الـ thread، والرد كلهم في `work/Worklists.tsx` بس** — وده تبع worklists اللي برّه الـ scope. `GET /portal/reviews/pending` مالوش UI.

---

## 9. Portal (account، linking، visit history)

### 9.1 Endpoints

| ✓ | Method | Legacy path | الجديد | مين | Ownership / tenant check — فين بالظبط | Frontend |
|---|---|---|---|---|---|---|
| [x] | GET | `/api/v1/portal/me` | نفسه | PATIENT | `accounts.findById(principal.patientAccountId)` | `state/portalSession.tsx`، `portal/PortalVisits.tsx`، `portal/PortalPrint.tsx` — ✔ A7 PR 1: name, email, identity line and linked clinics (`PortalProfileIT`) |
| [ ] | GET | `/api/v1/portal/facilities` | نفسه | PATIENT | `links.findByPatientAccountIdAndUnlinkedAtIsNull` | `portal/PortalInsurance.tsx` بس (**insurance برّه الـ scope**) — not ported (D19): the linked clinics are in `/portal/me` |
| [x] | GET | `/api/v1/portal/visits` | نفسه | PATIENT | الـ links الـ active → `findPortalHistory(patientIds)` (unscoped، الفلترة بالـ links) | `portal/PortalVisits.tsx`، `portal/PortalPrint.tsx` — ✔ A7 PR 2: without notes, with `has_notes` (`PortalVisitsIT`, `visits.test.tsx`); together with the single visit, 30 reads a minute per account (`PortalVisitsIT.reads_areLimitedPerAccount_andARefusedOneLeavesNoRow`) |
| [x] | GET | `/api/v1/portal/visits/{id}` | نفسه | PATIENT | `visits.findById` + filter: patient في الـ links، visible، مش voided → 404 | `portal/PortalVisitDetail.tsx` — ✔ A7 PR 2: with notes (`PortalVisitsIT.aVisit_showsNotesDepartmentAndFullCorrections`) |
| [ ] | GET | `/api/v1/patients/{patientId}/pending-accounts` | نفسه | RECEPTIONIST، NURSE، DOCTOR، ADMIN | `requirePatientInFacility` (tenant) + accounts UNVERIFIED بنفس الـ hash | `staff/PatientProfile.tsx` → `PendingAccountPanel.tsx` — not ported (D19): nothing to list, nobody registers themselves. Status is `GET /api/v1/patients/{id}/portal-access` |
| [x] | POST | `/api/v1/patients/{patientId}/link-account` | نفسه | RECEPTIONIST، NURSE، ADMIN | `requirePatientInFacility` (tenant)؛ الـ account (unscoped) لازم hash مطابق؛ `link.facility_id = TenantContext.get()` | `staff/PendingAccountPanel.tsx` — ✔ A7, in two steps since PR 2: `POST /api/v1/patients/{id}/portal-access/card-check`, the desk types the number from the card; then `POST /api/v1/patients/{id}/portal-access/setup-link`, a doctor hands over the link within 24 hours (`PortalAccessIT`) |
| [x] | POST | `/api/v1/patients/{patientId}/unlink-account` | نفسه | ADMIN | `requirePatientInFacility` (tenant) | **مفيش شاشة** — ✔ A7 PR 1: `POST /api/v1/patients/{id}/portal-access/unlink`, with a screen on the patient file (`PortalAccessIT.remove_unlinksThisClinicOnly_andAuditsIt`) |

### 9.2 Business rules / invariants

| ✓ | # | Rule | Class#method | Test | |
|---|---|---|---|---|---|
| [ ] | POR-R1 | Portal registration **عمرها ما بتربط account بـ person** (SEC-1)؛ الحساب `UNVERIFIED` و `person_id NULL` (DB: `ck_patient_account_unverified_is_unbound`) | `PatientAuthService.register` | `PortalIdentityBindingIT.registrationNeverTouchesTheExistingPerson` | ✅ — not ported (D19): the desk gives access, so nobody registers themselves |
| [ ] | POR-R2 | تسجيل برقم قومي متربط بالفعل أو email موجود = نفس رد التسجيل الجديد (cookie بنفس الشكل) + notify للصاحب الحقيقي | `PatientAuthService.register` | `LoginFailureUniformityIT.portalRegister_*` (2)، `PatientPortalIT.registeringAnAlreadyRegisteredNationalId…`، `RefreshCookieIT.register_duplicate_setsACookieOfIdenticalShape…` | ✅ — not ported (D19): the desk gives access, so nobody registers themselves |
| [ ] | POR-R3 | تسجيل UNVERIFIED مايقفلش الصاحب الحقيقي برّه (كذا account UNVERIFIED على نفس الـ hash مسموح؛ bound واحد بس) | `ux_patient_account_bound_national_id_hash` (WHERE status<>'UNVERIFIED') | `PortalIdentityBindingIT.anUnverifiedRegistrationDoesNotLockTheRealOwnerOut` | ✅ — not ported (D19): the desk gives access, so nobody registers themselves |
| [x] | POR-R4 | **Linking = الدليل:** موظف يقارن البطاقة in person؛ hash الـ account = hash الـ person بتاع الـ patient، وإلا `NationalIdMismatchException` | `PatientAccountLinkService.link` | `PatientAccountLinkServiceTest.link_whenAccountNationalIdHashDiffersFromThePatients_isRejected`، `PatientPortalIT.linkingAnAccountWhoseNationalIdDiffersFromThePatients_isRejected` | ✅ — ✔ A7: the desk checks the ID card (`PortalAccessIT.checkCard_verifies_andNeverReturnsALink`), and since PR 2 a doctor of that clinic hands over the link while the check is good (`PortalAccessIT.giveLink_afterTheCheck_returnsTheLinkOnce_andNamesTheDoctor`). **A setup link opens only the clinic that gave it**; finishing setup unlinks every other clinic (`PortalAuthIT.setup_fromAnotherClinicsLink_unlinksTheFirstClinic`). Only the patient adds a clinic to an account they already have, by signing in from the link: `POST /api/v1/portal/auth/link` (`PortalAuthIT.link_neverOpensTheClinicToAnAccountSomeoneElseSetUp`) |
| [x] | POR-R5 | Link واحد active لكل patient، وواحد لكل (account, facility) — race = 409 | `ux_link_active_patient`، `ux_link_active_account_facility`، `PatientAccountLinkService.link` | `PatientAccountLinkServiceTest.link_whenPatientAlreadyLinked_isConflict`، `PatientPortalIT.linkingAnAlreadyLinkedPatient_isConflict` | ✅ — ✔ A7 PR 1: `V12PatientPortalIT.aPatientHasOneActiveLink_butMayBeLinkedAgainAfterUnlinking` |
| [x] | POR-R6 | Link بيعمل bind للـ account على الـ person ويخليه VERIFIED؛ account تاني bound لنفس الرقم = 409 | `PatientAccountLinkService.link` | `PatientAccountLinkServiceTest.link_happyPath…/link_whenAnotherAccountIsAlreadyBoundToThisNumber_isConflict` | ✅ — ✔ A7 PR 1: one account per person, by a unique key (`V12PatientPortalIT.onePersonHasAtMostOneAccount`, `PortalAccessIT.giveLink_atTwoClinicsAtOnce_makesOneAccountAndOneOpenLink`) |
| [ ] | POR-R7 | Reception بتشوف **كل** الـ candidates الـ UNVERIFIED (حقول التأكيد بس) وربط الصح بيعمل bind له بس | `PatientAccountLinkService.pendingAccounts` | `PortalIdentityBindingIT.receptionSeesEveryCandidate_andLinkingTheRightOneBindsOnlyThatAccount`، `PatientPortalIT.pendingAccount_returnsOnlyConfirmationFields` | ✅ — not ported (D19): the desk gives access, so nobody registers themselves |
| [x] | POR-R8 | Unlink (ADMIN): soft (`unlinked_at` + reason)؛ لو مفيش link تاني الـ account يرجع UNVERIFIED و unbound | `PatientAccountLinkService.unlink` | — | ⚠️ — ✔ A7 PR 1: soft, with a reason; the account stays as it is (`PortalAccessIT.remove_unlinksThisClinicOnly_andAuditsIt`) |
| [x] | POR-R9 | Account مش linked = list فاضية (مش 403) | `PatientPortalService.visits` | `PatientPortalIT.unlinkedAccount_visits_isEmptyList_not403` | ✅ — ✔ A7: the clinic list (PR 1) and the visit list (PR 2, `PortalVisitsIT.whenAClinicRemovesAccess_theNextReadLacksIt`) |
| [x] | POR-R10 | Portal history = عبر كل الـ facilities المربوطة، newest first، من غير voided ومن غير `patient_visible=false` | `VisitRepository.findPortalHistory` | `PatientReviewDisputeIT.voidingADisputedVisit_stillRemovesItFromThePatientTimeline` | ⚠️ `patient_visible=false` مالوش test — ✔ A7 PR 2: `PortalVisitsIT.visits_comeFromEveryLinkedClinic_newestFirst/voidedAndHiddenVisits_areLeftOut_andAre404ById` |
| [x] | POR-R11 | Portal read-only؛ الكتابة الوحيدة = audit rows (+ الـ reviews في §8) | `PatientPortalService` | `PatientPortalIT.portalRead_writesAPatientActorAuditRow` | ✅ — ✔ A7 PR 2: `PortalVisitsIT.readingTheList_writesOneRowPerLinkedFile_andAVisitOneAtItsClinic` |
| [x] | POR-R12 | Suspended account: login بيعدي على الـ password الأول وبيرجع bad credentials؛ مايعملش refresh | `PatientAuthService.login`، `RefreshTokenService.refreshPatient` | `PatientAuthServiceTest.login_toASuspendedAccount…`، `LoginFailureUniformityIT.portalLogin_*` | ✅ (refresh ⚠️) — no suspended state in v1. An account whose setup is unfinished looks like a wrong password (`LoginFailureUniformityIT`) |

### 9.3 Tests

| Class | # | النوع |
|---|---:|---|
| `web/PatientPortalIT` | 9 | TC |
| `web/PortalIdentityBindingIT` | 6 | TC (`extends GuardianOtpTestBase` — برّه الـ scope) |
| `service/PatientAccountLinkServiceTest` | 6 | unit |

(+ `PatientAuthServiceTest`، `LoginFailureUniformityIT`، `RefreshCookieIT` تحت Auth. Frontend: `portalSession.test.tsx` في PR #119.)

### 9.4 Schema

```
patient_account                  (مش tenant-owned — global)
  id PK · national_id_hash varchar(64) NN · person_id FK person
  full_name varchar(200) NN · email varchar(255) NN UNIQUE · phone varchar(20) NN · password_hash varchar(100) NN
  birth_date · gender char(1) · governorate varchar(50) · birth_governorate varchar(50)
  status varchar(20) NN default 'UNVERIFIED' CHECK IN ('UNVERIFIED','VERIFIED','SUSPENDED')
  CHECK status <> 'UNVERIFIED' OR person_id IS NULL
  created_at NN · last_login_at
  UNIQUE (national_id_hash) WHERE status <> 'UNVERIFIED' · idx (national_id_hash) WHERE status='UNVERIFIED'

patient_account_link
  id PK · patient_account_id NN FK · patient_id NN FK patient · facility_id NN FK
  linked_at NN default now() · linked_by_user_id NN FK app_user · method varchar(50) NN · confirmation_note text
  unlinked_at · unlinked_by_user_id FK app_user · unlink_reason text
  UNIQUE (patient_id) WHERE unlinked_at IS NULL · UNIQUE (patient_account_id, facility_id) WHERE unlinked_at IS NULL
  idx: (patient_account_id)
  ⚠️ مفيش CHECK إن unlinked_at و unlinked_by_user_id و unlink_reason مع بعض
```

### 9.5 External dependencies
Email (`notifyDuplicateRegistration`، `notifyPasswordReset` — stub). SMS (`SmsNotifier` ← `LoggingSmsNotifier`، ✅ interface) — **مش مستخدم في الـ in-scope** (بيتستخدم في guardian OTP بس).

### 9.6 ADR-002 gaps
مفيش من الجدول.

### 9.7 Frontend
`state/portalSession.tsx`، `portal/PortalVisits.tsx`، `portal/PortalVisitDetail.tsx`، `portal/PortalEmpty.tsx` (PR #119 بيوجّه الـ linked patients لـ visits ويصلّح type بتاع `/portal/me`)، `staff/PendingAccountPanel.tsx`. **Unlink مالوش UI.** `portal.facilities` مستخدم في `PortalInsurance.tsx` بس.

---

## 10. Patient PDF history

### 10.1 Endpoints

| ✓ | Method | Legacy path | الجديد | مين | Ownership / tenant check | Frontend |
|---|---|---|---|---|---|---|
| [x] | GET | `/api/v1/portal/history.pdf` | نفسه | PATIENT | نفس `assembleHistory` بتاع الـ portal (الـ links الـ active) | `portal/PortalPrint.tsx` — ✔ A8: `?lang=AR` or `EN`, Arabic when missing (`PortalHistoryPdfIT`, `historyDownload.test.tsx`) |

### 10.2 Business rules / invariants

| ✓ | # | Rule | Class#method | Test | |
|---|---|---|---|---|---|
| [x] | PDF-R1 | الـ PDF = نفس الـ visits اللي في الـ portal (من غير voided ولا hidden)، كاملة مش collapsed | `PatientPortalService.historyPdf` | — | ⚠️ — ✔ A8: the portal's own list, with full notes, `PortalHistoryPdfIT.theFile_holdsEveryLinkedClinicsVisits_newestFirst_withNotes/hiddenWithdrawnAndUnlinkedVisits_areLeftOut` |
| [x] | PDF-R2 | Audit `PORTAL_EXPORT_HISTORY` لكل (facility, patient) link | `PatientPortalService.historyPdf` | — | ⚠️ — ✔ A8: `PortalHistoryPdfIT.eachDownload_isLoggedOncePerLinkedFile` |
| [x] | PDF-R3 | PDF صالح structurally، escape لـ metacharacters، صفحة فاضية لو مفيش محتوى، pagination | `PdfDocument` | `PdfDocumentTest` (4) | ✅ — ✔ A8: printed by a library now, `HistoryDocumentTest.clinicText_isTextOnly/noVisits_saysSo`, `OpenHtmlPdfPrinterTest` |
| [x] | PDF-R4 | **Arabic بيطلع `?`** (Helvetica بس، ASCII-fold) | `PdfDocument` | — | 🔀 مش مقبول لعيادات مصرية — قرار (font embedding = dependency جديدة) — ✔ A8 (fixed, D21): Arabic prints joined and right to left, `OpenHtmlPdfPrinterTest.arabicLettersAreJoined/mixedLines_keepNumbersAndLatin` |
| [x] | PDF-R5 | Staff token = 403 | chain | `PreProductionVerificationIT` | ✅ — ✔ A8: the patient chain, `JwtRealmIsolationIT`, `AuthorizationCoverageTest` |

### 10.3 Tests

| Class | # | النوع |
|---|---:|---|
| `pdf/PdfDocumentTest` | 4 | unit |
| `HistoryPdfGenerator` | **0** | — |

### 10.4 Schema
مفيش (بيقرا من visit/facility/app_user/department/patient_account).

### 10.5 External dependencies
مفيش (PDF writer مكتوب يدوي من غير library؛ `pom.xml` مفيهوش PDFBox).

### 10.6 ADR-002 gaps
مفيش.

### 10.7 Frontend
`portal/PortalPrint.tsx` (`portal.historyPdf` + `portal.visits` + `portal.me`؛ PR #119 بيعدّل فيه).

---

## 11. ADR-002 — ملخص

**`ADR-002` نفسه مش موجود في الـ legacy repo** (`docs/architecture/` فيها ADR-003 و ADR-004 بس، و `STEP0-REGISTRATION-FLOWS.md:11` بيقول كده). اشتغلت على الـ 6 بنود اللي انت سميتهم:

| ✓ | Gap | موجود في الكود اللي هيتنقل؟ | فين |
|---|---|---|---|
| [ ] | Local disk storage | **بشكل غير مباشر** | `LocalEncryptedIdDocumentStorage` (ID docs — برّه الـ scope)؛ الـ in-scope مربوط بيه عن طريق `ClinicStaffService.pending` → `IdDocumentRepository` و `staff_role.id_document_id` |
| [x] | ShedLock | **أيوه** | `CredentialCleanupService.scheduledCleanup` (03:30)، `IdempotencyCleanupService.scheduledCleanup` (03:15)؛ (`IdDocumentRetentionService` 03:00 برّه الـ scope). مفيش ShedLock في `pom.xml` (infrastructure A0; no such job yet: the purge job in `docs/LATER.md`) |
| [x] | In-memory rate limiter | **أيوه** | `RateLimiter`، `RateLimitFilter` (RedisRateLimiter A0; filter wired A2) |
| [ ] | `recordFailure` | **أيوه** | `LoginAttemptService.recordFailure` (lost update + race على الـ insert) |
| [x] | `TenantContext.clear()` | **أيوه** | `AuthService.acceptInvite`، `RefreshTokenService.refreshStaff` (+ `TenantFilterAspect` fail-open) (TenantScope in A0; call sites A2) |
| [x] | Seeder race | **أيوه** | `PlatformAdminSeeder.run` |

---

## 12. Out-of-scope — مش هيتنقل دلوقتي

**Controllers كاملة:** `ClaimController`، `InvoiceController`، `PayerController`، `PayerAdminController`، `PreauthController`، `CoverageController`، `ServiceCatalogueController`، `ContractController`، `PortalInsuranceController`، `DiagnosticReportController`، `ClinicalDocumentController`، `IdDocumentController`، `GuardianPortalController`، `GuardianshipController`، `PersonGuardianshipController`.

**Endpoints من controllers in-scope:** `POST /api/v1/auth/register-facility` (`AuthController`)، `POST /api/v1/staff/signup` (`StaffController`)، `GET /api/v1/me/wards` (`MeController`).

**Services:** `ClaimService`، `InvoiceService`، `InvoicePricing`، `BillingDates`، `BillingSequences`، `Billing*Exception`، `PayerService`، `ContractService`، `PreauthService`، `PreauthLedger`، `CoverageService`، `CoverageAssembler`، `CoverageSplit`، `ServiceCatalogueService`، `PortalInsuranceService`، `DiagnosticReportService`، `ClinicalDocumentService`، `PendingUploadCleaner`، `IdDocumentService`، `IdDocumentRetentionService`، `IdDocumentPublicIds`، `GuardianshipService`، `GuardianPortalService`، `GuardianOtpService`، `GuardianOtpLedger`، `TreatmentRelationshipGuard`، `StaffSignupService`.

**Packages:** `documents` (كله: S3 clinical + local ID storage)، `migration` (الـ Java migrations — الـ V1 الجديد بيبدأ من الـ schema النهائي)، `src/main/resources/static/` (الـ demo SPA القديم — `HOW-IT-WORKS.md`: "makes no HTTP call to this backend").

**Tables:** `billing_counter`، `invoice*`، `payment`، `insurance_claim`، `claim_*`، `payer*`، `preauth_*`، `patient_coverage*`، `portal_insurance_card`، `service_item`، `clinical_document*`، `diagnostic_report`، `lab_result_item`، `guardianship`، `guardian_access_otp`، `id_document`، `id_document_access_log`.

**Frontend:** `screens/lab/*`، `work/ConsentCapture.tsx`، `work/Worklists.tsx` (⚠️ بس فيه الـ disputes والـ void)، `staff/CoveragePanel.tsx`، `portal/PortalInsurance.tsx`، `portal/PortalResults.tsx`، `portal/PortalWards.tsx`، `onboarding/FacilityRegister/FacilitySubmitted/FacilityStatus/FacilitySetup/TrackRequest.tsx`، `auth/StaffSignup.tsx`، `auth/SignupStatus.tsx`، `onboarding/DemoAccounts.tsx`؛ وكل الـ `api/*.ts` بتاعتهم (`consent`، `coverage`، `diagnosticReports`، `documents`، `portalInsurance`، `worklists`، `facilityApplication`). (الـ frontend بينادي endpoints مش موجودة في الـ backend أصلاً: `/staff/signup/status-email`، `/auth/facility-application/reply`، `/facilities/{id}/documents`، `/patients/{id}/consent*`، `/patients/consent-worklist`، `/patients/national-id-worklist`، `/dashboard`، `/auth/forgot-password`.)

**Tests برّه الـ scope:** `ClaimIT`، `ClaimServiceTest`، `InvoiceIT`، `PreauthIT`، `CoverageIT`، `CoverageSplitTest`، `PatientCoverageSchemaIT`، `BackfillPatientCoverageIT`، `ServiceCatalogueIT`، `ServiceCatalogueSearchTest`، `ContractIT`، `DiagnosticReportIT`، `DiagnosticReportingJourneyIT`، `ClinicalDocumentIT`، `ClinicalDocumentServiceTest`، `DocumentJourneyIT`، `DocumentContentTypeTest`، `LocalEncryptedIdDocumentStorageTest`، `IdDocumentIT`، `IdDocumentServiceTest`، `IdDocumentRetentionServiceTest`، `JoinRequestIdDocumentIT`، `GuardianshipIT`، `GuardianOtpIT`، `GuardianOtpRateLimitIT`، `GuardianOtpIssuanceRateLimitIT`، `GuardianOtpPossessionJourneyIT`، `StaffSignupServiceTest`، `FacilityExportIT`، `FacilityExportSizeLimitTest` (export = Unknown)، `ClinicalFactAppendOnlyIT`، `ClinicalFactAuditIT`، `ClinicalFactLifecycleIT` (clinical facts = Unknown)، `MemberNumberCipherTest`، `NormalizedNameBackfillIT`/`RefoldNormalizedNamesIT` (migrations).

---

## 13. Unknowns — مش متأكد منها من الكود، محتاجة قرار

1. **Staging DB:** فيه بيانات حقيقية ولا لأ؟ مقدرش أوصلها.
2. ✅ **Closed by D29:** allergies only, one line each (§4.8). **Clinical facts** (`PatientClinicalFactController`، 6 endpoints، allergies): مش مذكورة لا في الـ in ولا الـ out scope. بس `PatientService.getProfile` و `MeProfileService` و `AddPatient.tsx` و `VisitWorkspace.tsx` و الـ gate في PR #117 كلهم معتمدين عليها.
3. **Data export** (`GET /api/v1/export/facility` و `/export/patients/{id}`، ADMIN): مش مذكورة. وكمان `HOW-IT-WORKS.md` بيقول إن الـ facility export بيرجّع diagnosis/notes لـ ADMIN — عكس قاعدة "ADMIN مالوش clinical read".
4. **القُصّر والـ INTERDICTED في الـ Beta:** من غير guardianship مش هيتسجلوا (ID-R22)، ومن غير companion مالهمش visits (VIS-R13). نمنع القُصّر من الـ Beta، ولا ننقل جزء من الـ guardianship (attest + companion) من غير guardian portal access؟
5. ✅ **Closed by D10 (A1):** one-call onboarding, `POST /api/v1/platform/facilities`. **Clinic onboarding:** `register-facility` (public admin self-signup) برّه الـ scope. يبقى الـ clinic والـ owner/admin الأول بيتعملوا إزاي في الـ Beta؟ seed؟ platform admin endpoint جديد؟ مفيش endpoint النهارده بيعمل كده.
6. ✅ **Closed by D27 (A10):** always on: no grace period, no `enabled` switch. **Doctor-credential gate:** PR #117 مش merged. الـ `enabled` switch يتنقل ولا الـ gate يبقى دايماً on؟ (`application-dev.yml` بيقفله، والـ legacy test suite القديم معتمد على كده.)
7. **Login limits (AUTH-R1):** الـ HMAC key منين (secret جديد؟)، وبيتطبق على portal login و platform login كمان ولا staff بس؟
8. ✅ **Closed by D14 (A2):** 72h, link shown once. **"Short-lived" invite:** الـ legacy 72h. الرقم المطلوب كام؟ والـ invite delivery: لسه باليد (link في الـ UI زي PR #120) ولا email provider؟
9. ✅ **Closed by D15 (A2):** deferred until an email provider exists; built for staff in D26. **Password reset في الـ Beta:** مفيش email provider، فالـ portal forgot-password مش بيوصل لحد. والـ staff مالهمش reset خالص. ننقله ولا نأجله؟ ولو اتنقل، الـ frontend (كود 6 أرقام) لازم يتغير لـ link بـ fragment.
10. ✅ **Closed by D21 (A8):** Arabic prints joined and right to left, with embedded fonts (`OpenHtmlPdfPrinterTest`, `HistoryDocumentTest`).
11. ✅ **Closed by D20 (A6):** doctors answer on the patient file, administrators get their own Reports page (A6 PR 2). **Dispute/void UI:** الشاشة الوحيدة في `Worklists.tsx` (worklists برّه الـ scope). ننقل جزء الـ disputes منها ولا نعمل شاشة جديدة؟ ونفس الكلام لـ amend (مالوش UI خالص) و unlink.
12. ✅ **Closed by D19 (A7):** yes, they stay visible; it is the patient's own history (`PortalProfileIT.me_keepsASuspendedClinic`, `PortalVisitsIT.aSuspendedClinicsVisits_stay`). **Portal + facilities مش verified:** `FacilityVerificationFilter` مش بيشتغل على `/portal/**`. يعني visits من clinic اتعملها SUSPEND بعد كده لسه بتظهر للـ patient وفي الـ PDF. ده مقصود؟
13. ✅ **Closed by D11 (A1):** no approve/reject in Beta; the pending list is unaccepted invites. **Staff pending queue:** بيعرض كل grants الـ PENDING، ومن ضمنهم grants الـ invites اللي لسه ما اتقبلتش. الـ admin يقدر يعمل approve لـ invite grant قبل الـ accept (والـ `app_user` لسه inactive). مش واضح إذا كان مقصود. ومن غير public signup، هل الـ approve/reject محتاجين أصلاً؟
14. ✅ **Closed by D12 for A1's tables** (`patient.*`, `visit.*`, `access_log.*` stay open for their phases). **الأعمدة المربوطة بحاجات برّه الـ scope في الـ V1 الجديد:** `patient.insurance_provider/insurance_number`، `facility.type` (LAB/RADIOLOGY_CENTER)، `staff_role.id_document_id`، `staff_role.syndicate_number`، `app_user.role` (legacy single role)، `app_user.license_number`، `access_log.via_guardianship_id`، `person.capacity_override`، `visit.companion_*`، `patient.mrn` (مفيش كود بيكتبه)، و `staff_type` (LAB_TECHNICIAN/RADIOLOGIST/BILLING_OFFICER). نشيلهم ولا نسيبهم؟
15. ✅ **Closed by D9 (A1):** HMAC-SHA256, `NATIONAL_ID_PEPPER` min 32. **National-ID hash:** `SHA-256(pepper ‖ id)` مش HMAC-SHA256. لو الـ V1 جديد ومفيش data، ده وقت التغيير — بس ده بيغير كل الـ hashes، فمحتاج قرار.
16. ✅ **Closed (2026-12-23):** yes, as files without an ID, with the list of the ones that wait on the Patients page; guardians stay open (ID-R22). **`EMERGENCY_UNIDENTIFIED` registration** (placeholder patient، `pending_completion`، national-ID worklist): جزء من "تسجيل patient"؟ الـ worklist بتاعه برّه الـ scope.
17. **Idempotency layer:** ينتقل؟ الـ frontend مش بيبعت `Idempotency-Key`، والـ mode `LOG_ONLY`.
18. **Redis:** الـ Beta فيه Redis؟ الـ lookup cache والـ session cache الاتنين fail-open، فممكن نأجلهم. ولو هنحل الـ in-memory rate limiter بـ Redis، يبقى لازم.
19. **ترتيب الـ audit commit:** الـ `AccessLogWriter` بيكتب في `REQUIRES_NEW` من `@AfterReturning`. مش متأكد من الترتيب بين الـ aspect والـ `@Transactional` proxy: لو الـ outer tx فشلت في الـ commit بعد ما الـ audit اتكتب، هيفضل audit row لـ visit مش موجودة. محتاج test عشان أتأكد.
20. **`PortalIdentityBindingIT`** معتمد على `GuardianOtpTestBase`. لازم يتعاد كتابته على base تاني.
21. **Test counts:** اتعدّت static، ومفيش حاجة اتشغلت. `HOW-IT-WORKS.md` (أقدم) بيقول 307 unit test عدّوا، والـ ITs ما اتشغلتش في البيئة بتاعته. الـ CI بيشغّل `mvn verify` (بـ ITs) من PR #97، بس معنديش نتيجة آخر run.
