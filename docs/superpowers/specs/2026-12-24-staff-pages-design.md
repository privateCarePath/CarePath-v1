# Staff member page, My account and forgotten passwords: design

Approved by the owner on 2026-12-24 ("Pages and password fix", then "Approve design").

Roadmap phase A9, fourth piece. It replaces the old app's `StaffProfile.tsx` and `Account.tsx`, and
makes decision D15 true: "a staff member who forgets a password is re-invited".

## Why

A clinic should manage its own team without the operator. Today it can't. Tested on 2026-12-24:

- A new link for someone who already joined is refused (`USER_ALREADY_ACTIVE`).
- Removing them and inviting them again with the same email is refused (`EMAIL_TAKEN`).
- So is sending an invite again after cancelling it.

A person who forgets a password, or whose role changes, can only come back with another email. Nobody
can change their own password.

## Goals

- An administrator sees one staff member's details, and can give them a new password link.
- Anyone who was removed, or whose invite was cancelled, can be invited again with the same email.
- Every staff member sees their own details and can change their own password.
- Setting a password ends every other session of that person at once.

## Non-goals

- The person's own medical record. The patient portal has it.
- A list of the visits someone wrote. An administrator who isn't clinical staff can't open patient files.
- Changing a name or an email, two-step sign-in, a list of devices (B7), or reset by email (D15).
- The doctor's licence (A10).
- A clinic whose only administrator forgot the password. That needs the operator, as a separate piece.

## What people see

### Staff member page: `/staff/team/{person}`, administrators only

Opened from a name in the Staff list.

```
‹ Staff
Dr Hana Adel                       [ New password link ]  [ Remove ]
Doctor · Admin

Email              hana@example.com
Specialty          Neurology
Joined             3 December 2026
Visits recorded    34, the last on 23 December 2026
```

"New password link" first asks:

```
A new password link for Dr Hana Adel?
Give the link only to them. Their password works until the link is used.
Then they are signed out on every device. Their account shows that you made the link.
                                                  [ Cancel ]  [ Create link ]
```

Then the link appears once, with copy, WhatsApp and QR code, like an invite. On your own page neither
button is there; "Change your password in My account" is there instead.

### Former staff: a third tab in the Staff list

```
[ Active ]  [ Invites ]  [ Former ]
Dr Hana Adel    hana@example.com    Doctor          [ Invite again ]
```

"Invite again" keeps the name and email, and asks for the roles they will have now.

### My account: `/staff/account`, all staff

Opened from your name in the top bar.

```
My account
Name        Dr Hana Adel
Email       hana@example.com
Clinic      Nile Clinic
Roles       Doctor (Neurology), since 3 December 2026
            Admin, since 3 December 2026

Password
Last changed on 24 December 2026, with a link made by Mona Adel.
If you didn't ask for that link, tell another admin at your clinic.

Current password  [            ]
New password      [            ]
New password again[            ]
[ Change password ]
You stay signed in here, and are signed out everywhere else.
```

### Words

| Text | Arabic | English |
|---|---|---|
| Back | الموظفون | Staff |
| Visits | زيارات سجّلها | Visits recorded |
| Visits, value | {n}، آخرها {date} | {n}, the last on {date} |
| No visits | لسه مفيش | None yet |
| Link button | رابط كلمة مرور جديدة | New password link |
| Link question | رابط كلمة مرور جديدة لـ {name}؟ | A new password link for {name}? |
| Link explanation | ادّي الرابط لصاحبه بس. كلمة المرور الحالية شغالة لحد ما الرابط يتستخدم. بعدها هيخرج من كل الأجهزة، وحسابه هيوضّح إنك إنت اللي عملت الرابط. | Give the link only to them. Their password works until the link is used. Then they are signed out on every device. Their account shows that you made the link. |
| Link confirm | أنشئ الرابط | Create link |
| Link ready | الرابط جاهز | The link is ready |
| Link message | أهلًا، ده رابط كلمة المرور الجديدة لحسابك في {clinic} على CarePath. الرابط يعمل مرة واحدة وصالح حتى {date}:\n{url} | Hello, this is the link to choose a new password for {clinic} on CarePath. It works once and until {date}:\n{url} |
| Own page | غيّر كلمة المرور من حسابي | Change your password in My account |
| Tab | سابقون | Former |
| Former intro | ناس كانوا بيشتغلوا هنا. تقدر تدعيهم تاني بنفس الإيميل. | People who used to work here. You can invite them again with the same email. |
| Former, empty | مفيش موظفين سابقين. | No former staff. |
| Invite again | ادعُه تاني | Invite again |
| Email of a former member | الإيميل ده بتاع حد كان بيشتغل هنا. لو هو نفس الشخص، ادعُه من "سابقون". لو حد تاني، استخدم إيميل مختلف. | This email belongs to someone who used to work here. If it's the same person, invite them from "Former". If not, use a different email. |
| Sign-in page | نسيت كلمة المرور؟ اطلب رابط جديد من مسؤول العيادة. | Forgot your password? Ask your clinic's admin for a new link. |
| Link page, title | اختار كلمة مرور جديدة | Choose a new password |
| Link page, done | كلمة المرور اتغيّرت. ادخل بيها دلوقتي. | Your password is changed. Sign in with it now. |
| Link page, bad link | الرابط ده مبقاش شغال. اطلب رابط جديد من مسؤول العيادة. | This link no longer works. Ask your clinic's admin for a new one. |
| My account | حسابي | My account |
| Last changed | آخر تغيير {date}. | Last changed on {date}. |
| Changed by a link | آخر تغيير {date}، برابط عمله {name}. | Last changed on {date}, with a link made by {name}. |
| Didn't ask | لو ماطلبتش الرابط ده، بلّغ مسؤول تاني في العيادة. | If you didn't ask for that link, tell another admin at your clinic. |
| Fields | كلمة المرور الحالية · الجديدة · الجديدة تاني | Current password · New password · New password again |
| Button | غيّر كلمة المرور | Change password |
| Note | هتفضل داخل هنا، وهتخرج من أي جهاز تاني. | You stay signed in here, and are signed out everywhere else. |
| Wrong current | كلمة المرور الحالية مش صح. | The current password isn't right. |
| Done | كلمة المرور اتغيّرت. | Your password is changed. |

Role names, password rules and the general errors use the words the screens already have.

## Approaches considered

1. **A password link from the administrator (chosen).** It reuses the invite: one-time, handed over by
   hand, nothing to pay for. An administrator could use a link themselves; STP-6 makes that visible.
2. **Reset by email.** Nobody at the clinic is involved, but it needs an email provider, which D15 put off.
3. **The administrator types a temporary password.** The least work, but someone else then knows the
   password, and it tends to stay.

For coming back with the same email:

1. **Reopen the same login (chosen).** Old visits and log lines stay under one person.
2. **A new login, with the old one's email set free.** One person would have two histories, and the
   number of visits on their page would start again.

## Rules

- **STP-1 Who.** The staff member page, the link, the Former tab and "Invite again" are for
  administrators of a verified clinic. My account is for every staff member, and for the administrators
  of a clinic still in review.
- **STP-2 Own clinic only.** Another clinic's person answers the same 404 as one nobody has.
- **STP-3 The page is for current staff.** Someone with no active role here has no page. The Former tab
  lists them if they had joined; an invite that was never accepted isn't listed.
- **STP-4 Visits recorded** counts the visits they recorded at this clinic. Corrections aren't counted
  again and withdrawn visits are left out. No patient, date list, diagnosis or notes. The line is there
  only for a doctor, or for someone with a recorded visit.
- **STP-5 Password link.** For someone with an active role, never for yourself. It works once, for 24
  hours, and a new one cancels the one before. Removing the person cancels it. It never adds a role.
- **STP-6 It can't be hidden from the person.** The link records which administrator made it. If the
  last password change used a link, My account says so and names them. That includes the link of an
  "Invite again", so an administrator can't quietly take over a login by removing its owner first. The
  very first invite isn't shown this way.
- **STP-7 Setting a password ends the sessions.** By a link, by an invite or in My account: every
  earlier session of that person stops on its next request, also one being renewed at that moment.
  Changing it in My account keeps the device it was done on signed in. It also closes a password link
  that is still open (found while planning), or an administrator could undo the change with it. Two
  changes at the same moment run one after the other.
- **STP-8 Changing your own password** needs the current one. Five tries in ten minutes, and it is
  refused if the limiter can't be reached. A wrong try doesn't lock the sign-in page.
- **STP-9 A used link also clears a sign-in lock,** or someone who forgot would wait up to 30 minutes.
- **STP-10 A login keeps its person.** "Invite again" can't change the name or email: past visits and log
  lines show the login's name. An email of former staff typed in the invite form is refused with
  directions to the Former tab, without naming the person.
- **STP-11 A cancelled invite that was never accepted** can be sent again from the invite form, with a new
  name and roles. Nothing was recorded under that login.
- **STP-12 Invite again** opens the roles chosen now, and no earlier one. The old password doesn't work;
  they choose a new one from the link.
- **STP-13 Secrets.** A link and a password are never logged, never in a page address the server sees,
  and never in a `toString`. Only the link's fingerprint is stored. The answer with a link is `no-store`.

## API

| Method and path | Who | What |
|---|---|---|
| `GET /api/v1/clinic/staff/people/{personId}` | ADMIN | One person: name, email, roles with specialty and date, number of visits, last visit |
| `POST /api/v1/clinic/staff/people/{personId}/password-link` | ADMIN | The link and when it ends, 201 |
| `GET /api/v1/clinic/staff/former` | ADMIN | Former staff: person, name, email, earlier roles |
| `POST /api/v1/clinic/staff/people/{personId}/invite` | ADMIN | `staff_types`, `specialty`; answers like an invite, 201 |
| `GET /api/v1/me/profile` | any staff | Name, email, clinic, roles, last password change and who made its link |
| `POST /api/v1/auth/change-password` | any staff | `current_password`, `new_password`; answers with a new session |

- `POST /api/v1/auth/accept-invite` takes both kinds of link. It already has the limits and the robot
  check. The link itself says which kind it is; the page's address only chooses the words.
- The page of a password link is `/new-password#token=…`. An invite stays `/invite#token=…`.
- `GET /api/v1/staff/{staffRoleId}/profile` is removed. No screen calls it, and it is open to every role.
- New error codes, all 409 except the last, which is 400: `FORMER_STAFF_EMAIL`, `OWN_PASSWORD_LINK`,
  `STAFF_STILL_HERE`, `CURRENT_PASSWORD_WRONG`. The last is never 401, which would make the page renew
  its session and try again.

## Data: migration V17

- `app_user`: `credential_version` (0 at first, up by one with every password set), `password_changed_at`,
  `password_link_by` (the administrator whose link the last change used; empty after the
  first invite and after the person's own change).
- `refresh_token`: `credential_version`. A session made before the latest password can't be renewed.
- `invite_token`: `purpose` (`INVITE` or `PASSWORD`, `INVITE` for the rows there now) and `issued_by`
  (empty for the rows there now, and for links the platform operator makes).
- An index on the visit's doctor and time, for the count.

No new table, so no new grants. The access token of staff gains the credential version, as the
patients' has. Nobody is signed out by the release: an open page renews its session once.

## My calls

- **24 hours** for a password link, not the 72 of an invite: it opens an account that already has access.
  `PASSWORD_LINK_TTL` changes it.
- **An administrator can make a link for another administrator.** They can already remove one.
- **Verifying a clinic makes its invites last longer.** Password links are left out of that.
- **The buttons aren't there while a clinic is in review**, and names aren't links. Only administrators
  work in it then.
- **One pull request**, backend and pages together.

## Known limits

- My account shows the last change only. If an administrator used a link and the person then got
  another, the first is still in the database but on no screen.
- For passwords set before this release, My account shows no date.
- An administrator who works at a clinic alone can't get a link from anyone there.
- A reload in the seconds of a password change can ask for sign-in again.

## Tests

Written first, each failing before its code.

- **Backend, against a real database:** every row of the "Why" list, now working; each rule STP-1 to
  STP-13; every other role, another clinic and a clinic in review refused; a link used twice, late,
  replaced, or after removal; two administrators inviting the same person at once; a session being
  renewed while the password changes; the last-administrator rule unchanged.
- **Migration:** existing logins, sessions and open invites still work after V17.
- **Pages:** both languages; the link shown once; the form's errors; the own page; the Former tab; the
  menu for each role; My account in a clinic in review.
- **In a browser:** Arabic and English, phone and desktop, both directions, and the whole path: forget,
  link, new password, old device signed out.
- `AuthorizationCoverageTest` and `PendingClinicGateIT` name the endpoints, and `docs/api/contract.txt`
  is regenerated.
