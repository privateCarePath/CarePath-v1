# Sharing a record by QR (B6): design

**Date:** 2026-12-30 · **Roadmap:** B6, decision D32
**Status:** approved by the owner on 2026-12-30: the recommended answer to each of Q1 to Q4 (A), and the points under
"What the prompt says, and what the code says". Plan: [`2026-12-31-record-sharing.md`](../plans/2026-12-31-record-sharing.md).

The owner's prompt was written against `ff3f380`. I checked it against `main` at `6daabbd`.

**Settled while building:**

- The 24 hours count from the doctor's request, not from the patient's press. The consent text names the time, and the
  share must end at the time the patient read. The difference is 5 minutes at most.
- `open` also takes `language`, because the server sends the consent text. `state` and `open` carry `trial: true` on
  trial, so that both screens can show the banner.
- With the setting off the addresses don't exist at all, so even a wrong role or a bad body gets the plain 404.
- The doctor gets no ids of another clinic's visits, and of the patient's reviews only the reports, as in the PDF.
- An opening counts under the newest share that had begun by then, so a read that was under way when the patient pressed
  Stop still shows.

## Why

A patient with a file at clinic A sits with a doctor at clinic B. The doctor sees nothing from A. This is what
CarePath is for: one record, and the patient is the one who opens it. B6 waited for an SMS provider. A QR code on the
doctor's screen and the patient's own portal account do the same job without one.

Below, **clinic B** is where the doctor works, and **clinic A** is any other clinic linked to the patient's account.

## Goals

- With the patient's consent on their own phone, one doctor reads the patient's visits and allergies from other
  clinics, for a limited time.
- The patient sees who can read, until when, and each time it was opened, and can stop it at once.
- Until the patient agrees, clinic B learns nothing: not that there is an account, not that there are other clinics.

## Non-goals

SMS, tests and scans and attachments, emergencies without consent, sharing with a whole clinic, minors, the
ministry's platform. No table or column is made for them.

## Anti-goals (a failure even if it works)

- A staff query that reaches another clinic's row without starting at a share that is open now.
- A copy of clinic A's data in clinic B's file.
- A screen that says or hints that something was left out, or that there are no allergies when that isn't known.
- A read that the patient can't see.
- A refusal that the doctor can tell from a patient who did nothing.

## What the prompt says, and what the code says

| Prompt | What I found | This design |
|---|---|---|
| The queue design holds `V23` and isn't built | It is on `main` now (D31), and used `V23` | The migration is **`V24`**, and the decision D32 |
| Rule 6: "exactly what the patient sees in the portal", and withdrawn visits don't show | **These two disagree.** The portal does show a withdrawn visit if this patient had reported it, without its text (`PortalVisitRepository`) | The content of the PDF (D21), which leaves withdrawn visits out: SHR-6 |
| Rules 2 and 4: a refusal gives both sides a general message; before consent the doctor learns nothing | **A refusal the doctor can see breaks rule 4.** Only someone signed in to a portal account can refuse, so "refused" tells the doctor that there is one | The doctor's screen says the same for refused, wrong person and not scanned, and only when the 5 minutes are over: SHR-4 |
| Rule 2: a file without an ID can't ask | A **passport** file can't either: portal accounts need a national ID (POR-2), so its QR could never work. An **emergency file** linked to the patient's own takes nothing new (EMG-12) | Refused with the codes that exist, `PORTAL_NEEDS_NATIONAL_ID` and `PATIENT_FILE_LINKED` |
| Rules 9, 10 and 14: 404 when it has ended | Two cases are answered before our code runs, as on every staff page: a suspended clinic gets 403 `FACILITY_NOT_VERIFIED`, and a doctor who was removed gets 401 | Those stay. Everything else is 404. The share's own query checks both again anyway |
| Rule 10: a new password from a setup link ends it | Such a setup also disconnects every clinic but one (POR-5). Signing in from a link (POR-5a) changes no password | A share remembers the account's `credential_version` and dies when it changes. POR-5a ends nothing |
| Rule 11: each read writes a line on the patient's file at B | `AccessLogWriter` does it as it is. Clinic B's administrator therefore sees the line, which is right: it is their doctor | A new action, `VIEW_SHARED_RECORD` |
| "Older tests stay green without a change" | True for visits and the portal. But `PatientActivityTest` lists every action there is, so a new action needs **a line added** to it, and to nothing else that exists except the tables `CLAUDE.md` names | Added lines only; no expectation is changed or skipped |
| Rule 12: off by default, not with real patients before the lawyer | A yes/no switch can't tell a demo from the real thing | One setting with three values: SHR-12 |
| Rule 8: no printing or copying | A web page can leave itself out of printing. It can't stop a screenshot, a photo or a pen | We don't offer either, and say so under "How someone could abuse it" |

The rest of the prompt's facts hold: the tenant filter, `recordStaffAccess` refusing a patient who isn't at the
actor's clinic, the patient's log showing linked clinics only, and `qrcode` already in use.

## Questions for the owner

**Q1. Where is the QR?**

| | Good | Bad |
|---|---|---|
| **A. On the doctor's screen (recommended)** | The patient agrees to a named doctor at a named clinic. Nothing on the patient's phone is worth photographing. Works with any phone's own camera | The patient has to be able to sign in, there and then |
| B. On the patient's phone, with a code the doctor types | The patient starts it, and can prepare before the visit | A clinic computer has no camera, so it is a typed code: it can be guessed or overheard. The patient agrees to whoever types it first. It needs a second confirmation to be as safe as A |

**Q2. How long does it last?**

| | Good | Bad |
|---|---|---|
| **A. 24 hours (recommended)** | One rule, easy to say: "until tomorrow at 8:15 pm". The doctor can look again the next morning | Longer than the visit itself |
| B. Until the clinic's day ends (05:00) | The shortest that fits a visit | A patient who comes at 4 am gets one hour, and one at 10 am gets nineteen. Hard to explain |
| C. The patient chooses | Most control | One more question on a small screen, while the doctor waits. Most people press what is already chosen |

**Q3. Does the patient choose the clinics?**

| | Good | Bad |
|---|---|---|
| **A. All ticked, and any can be unticked (recommended)** | One tap for most, and a real choice for a patient who has something private | The patient may untick what the doctor needed. SHR-7 covers that without giving it away |
| B. All or nothing | Simpler | A patient with one private clinic has to refuse everything |
| C. None ticked | The clearest consent | Slower, and easy to miss one. **The lawyer may want this one:** a box ticked in advance is a weak consent in some laws (question L2) |

**Q4. Where does the patient see who opened it?**

Today's page, "Who opened my record", starts at the clinics linked to the account now and never searches by person
(PAL-2, PAL-3). It shows the job, never a name.

| | The query | Privacy |
|---|---|---|
| **A. On the new page, under each share (recommended)** | Starts at the account's own shares, then reads that doctor's `VIEW_SHARED_RECORD` lines on that one file, between the share's start and end. `ix_access_log_patient` already serves it | Clinic B is named because the patient agreed to it by name. Nothing else that clinic B does shows, and PAL-3 stands as it is |
| B. Widen "Who opened my record" | A second source has to be merged into a paged list: linked clinics, plus some lines of clinics that aren't linked | PAL-2 and PAL-3 need an exception, and a mistake in it would show the patient the rest of clinic B's lines. The page never gives names, but here the patient knows the doctor's name |

With A, if clinic B **is** linked to the account, the opening also shows on "Who opened my record", as "Opened your
record from your other clinics". One added sentence there points to the new page for the clinics that aren't linked.

## Rules

The numbers are the prompt's. From SHR-15 on they are mine.

- **SHR-1 Who asks.** A `DOCTOR` whose role at the clinic is active and whose licence is verified (`DoctorGate`), from
  a file at their own clinic. Both are checked when asking, when the patient agrees, and on every read. Nurses,
  reception and administrators get 403. An administrator who is also a doctor asks as the doctor.
- **SHR-2 The same person.** The account that agrees must belong to the person of the file
  (`PatientFiles.personOf`). This is checked when the code is opened, when it is agreed to, and on every read. If it
  isn't the same person, the phone shows the general message, without the doctor's name, and nothing is made or used
  up: the right patient can still scan the same code. Only a file with a national ID can ask.
- **SHR-3 The request.** A random 256-bit token (`Tokens`), of which only the SHA-256 is stored. It is in the link's
  fragment (`{APP_BASE_URL}/portal/share#token=…`), then in a request body, never in an address. It works for 5 minutes
  and once. A new request by the same doctor for the same file ends the one before.
- **SHR-4 Nothing leaks.** The QR looks the same for every file with a national ID. The doctor's screen knows three
  states: nothing open, waiting until a time, open until a time. Refused, wrong person, no account, no other clinics,
  and never scanned are all "waiting" until the 5 minutes end, and then the same message. The patient is told that the
  doctor isn't told.
- **SHR-5 Consent.** One press of "I agree" writes one row that is never changed: the account, the doctor, the clinic,
  each clinic agreed to, the version and language of the text, and the time. At least one clinic is needed. The server
  sends the text and the page shows it, so the version on record is the text the patient saw; if it has changed
  since, the page shows the new one and asks again.
- **SHR-6 What the doctor sees.** From the clinics agreed to: the visits with their corrections and notes, and the
  allergies. Clinic B itself isn't among them, because its visits are already in the file. A visit hidden from the
  patient, or withdrawn, isn't in the answer, and no number counts it. A visit the patient reported shows with the
  report and the clinic's answers, as in the PDF (D21). Emergency files linked at clinic A are included, as in the portal.
- **SHR-7 One sentence, always.** Above every shared record: "This is what the patient agreed to share. It may not be
  their whole medical history." The same words whatever was left out. A clinic that the patient unticked or that removed
  its link is simply absent. Allergies keep their three answers for each clinic (D29): a clinic that wrote nothing says so, and a
  failed read shows an error, never "none".
- **SHR-8 Reading only.** No button changes, prints or copies anything into clinic B's file. Printing the page gives a
  line saying that it can't be printed.
- **SHR-9 The end.** A share ends by itself after the time in Q2, or when the patient presses Stop. Every request
  reads both from the database, without a cache.
- **SHR-10 It also stops** when that doctor role ends, the licence is withdrawn, clinic B is suspended, the
  patient's password is replaced from a setup link, or the doctor's password is replaced in any way (an administrator
  can make a link that sets it). A share belongs to one role, one licence decision and one password of the doctor's
  login, so inviting the doctor again or verifying a new licence doesn't bring it back. If clinic A removes its link, its visits are gone
  from the next request, and linking again doesn't bring them back into the same share.
- **SHR-11 The log.** Each read writes a `VIEW_SHARED_RECORD` line on the patient's file at clinic B, in the same
  transaction: if the line can't be written, nothing is shown. The patient sees each of them (Q4), whether or not clinic B is
  linked. Clinic A is told nothing, and nothing about the share is in its log or on its screens.
  After a setup with a new password the list of shares starts empty, as every other clinic is gone then too (POR-5):
  older shares name the patient's other clinics and doctors, and whoever finished the setup may not be the patient.
- **SHR-12 Off until the lawyer has answered.** `RECORD_SHARING` is `off`, `trial` or `on`, and `off` when it isn't
  set. Off: every endpoint below answers 404 like an address that doesn't exist, no button or menu entry shows, and no
  share can be read, including one made earlier. Trial: it works, with a banner on both screens, "Trial. Made-up data
  only." On: the app refuses to start while the consent text is marked as a draft.
- **SHR-13 Limits.** Requests: 20 an hour for each doctor. Opening, agreeing and refusing: 20 in 10 minutes for each account.
  Both are refused if Redis is down. Reads: 30 in 10 minutes for each doctor, let through if Redis is down, because the
  database still decides who may read. The patient's list shares the 30 a minute of the portal. **Stop is never limited.**
- **SHR-14 Someone else's.** A patient of another clinic is 404, and so is reading another doctor's share at the same
  clinic. That doctor's state answer is `NONE`, the same as if there were no share.
- **SHR-15 An unattended screen.** The shared record closes after 5 minutes without a touch, and opening it again is
  a new line in the log. It is kept in memory only, and every answer is `no-store`.
- **SHR-16 A share that stops while it is on the screen.** The page asks every 15 seconds whether it is still open. If
  it isn't, or if no answer has come for 60 seconds, the record leaves the screen. This question returns no medical
  data and writes no line. The time is taken from two clocks, the laptop's and the page's own, and the longer counts:
  a laptop that slept closes the record when it wakes, and a clock that is set back keeps nothing open.
- **SHR-17 One share for each doctor and patient.** Agreeing to a new request ends the older share. The doctor can ask
  again while a share is open, for example when a clinic was left out. The open share stays as it is until the patient
  agrees, and the doctor hears no more about the new code than about a first one: it waits, then its time is over.
  The patient's page says what they already share with this doctor, that a yes replaces it, and that a no leaves it.
  A record that is on the screen when they agree is closed, because the new share may have fewer clinics. The page says
  why, and the new one opens on a press.
- **SHR-18 A suspended clinic A** stays in the share, as it stays in the portal (POR-12): the history is the patient's.

## What people see

### The doctor, in the patient's file

A panel beside Portal access, for doctors with a verified licence:

```
Record from other clinics                       [Ask for their record]
```

While a share is open:

```
Record from other clinics
Open until 31 December, 8:15 pm
[Open their record from other clinics]  [Ask again]
If a clinic is missing, ask again. What the patient agrees to then replaces this.
```

The code, both times:

```
Ask the patient to scan this with their phone's camera
              [ QR ]
      Works for 4:32
Waiting for the patient…
The patient sees your name and your clinic, and decides.      [Cancel]
```

When the patient agrees, the window closes and the record opens by itself, on its own page:

```
‹ Back to the file
Sara Mahmoud: from other clinics                Open until 31 December, 8:15 pm
! This is what the patient agreed to share. It may not be their whole medical history.

Nile Clinic
  Allergies   Penicillin · rash                      written 3 December 2026
  12 December 2026 · Dr Mona Adel, Neurology
  Migraine
  Notes …
     Correction, 14 December 2026 …
     The patient reported this visit: "Some details are wrong" · The clinic answered …

Delta Clinic
  Allergies   Nothing written here. That doesn't mean the patient has none.
  …
```

### The patient, on the phone

`/portal/share#token=…`. The token leaves the address bar at once and is kept in memory. A patient who isn't signed
in signs in on this same page and goes on from there.

```
Dr Mona Adel, Neurology
Nile Clinic
wants to see your record from your other clinics.

[x] Delta Clinic
[x] Giza Clinic

What they will see: your visits, with the doctors' notes and anything you reported
about them, and your allergies.
Until tomorrow, 31 December, 8:15 pm. They can only read.
You can stop it at any time, from "Who can see my record".
Agree only if you are with this doctor now.

[ I agree ]        [ No ]
If you say no, the doctor isn't told.
```

- **No other clinic linked:** "You have no other clinics linked to your account, so there is nothing to share." There
  is no "I agree".
- **Expired, used, replaced or not for this account:** one message for all four.
- **The connection drops after "I agree":** the page says that it doesn't know whether it was saved and offers "Check",
  which reads the list below. Nothing is agreed to twice.

`/portal/sharing`, in the portal's top bar:

```
Who can see my record
Dr Mona Adel, Neurology · Nile Clinic                                   [Stop]
Until 31 December, 8:15 pm · Delta Clinic, Giza Clinic
Opened: 30 December, 8:16 pm · 8:40 pm

Ended
Dr Karim Fathy · Giza Clinic · 2 to 3 December · you stopped it · never opened
```

### Texts

| Where | Arabic | English |
|---|---|---|
| Panel | ملفه من العيادات التانية | Record from other clinics |
| Ask | اطلب ملفه من العيادات التانية | Ask for their record from other clinics |
| Scan | خلّي المريض يصوّر الكود ده بكاميرا موبايله | Ask the patient to scan this with their phone's camera |
| Time left | الكود شغّال لمدة {time} | Works for {time} |
| Waiting | مستنيين المريض… | Waiting for the patient… |
| Under the QR | المريض هيشوف اسمك وعيادتك، وهو اللي يقرر. | The patient sees your name and your clinic, and decides. |
| Time is over (always the same) | وقت الكود خلص، ومفيش ملف اتفتح. تقدر تعمل كود جديد. | The code's time is over, and no record was opened. You can make a new one. |
| Open | افتح ملفه من العيادات التانية · مفتوح لحد {time} | Open their record from other clinics · open until {time} |
| Ask again, beside an open share | اطلب تاني · لو فيه عيادة ناقصة، اطلب تاني. اللي المريض هيوافق عليه ساعتها بيحل محل ده. | Ask again · If a clinic is missing, ask again. What the patient agrees to then replaces this. |
| Time over, with an older share | وقت الكود خلص. اللي المريض شاركه قبل كده لسه مفتوح. | The code's time is over. What the patient shared before is still open. |
| **Fixed sentence** | ده اللي المريض وافق يشاركه، وممكن ميكونش كل تاريخه المرضي. | This is what the patient agreed to share. It may not be their whole medical history. |
| It stopped | المشاركة وقفت، والملف اتقفل. | The sharing has ended, and the record is closed. |
| A newer share replaced it | المريض وافق على طلب أحدث، فقفلنا الملف ده. · افتح اللي متشارك دلوقتي | The patient agreed to a newer request, so this record is closed. · Open what they share now |
| Closed by itself | قفلنا الملف عشان الشاشة كانت سايبة. | The record was closed because nobody was using the screen. |
| No answer for 60 s | مش قادرين نتأكد إن المشاركة لسه شغّالة، فقفلنا الملف. | We can't check that the sharing is still open, so the record is closed. |
| Not loaded | الملف ماتحمّلش. ده مش معناه إنه فاضي. | The record couldn't be loaded. That doesn't mean it is empty. |
| Instead of a printout | الصفحة دي مش للطباعة. | This page can't be printed. |
| Patient: title | طلب من {doctor}، {clinic}: فتح ملفك من عياداتك التانية | {doctor}, {clinic}, wants to see your record from your other clinics |
| Patient: already sharing with this doctor | إنت مشارك ملفك من {clinics} مع الدكتور ده، لحد {date}. لو وافقت، العيادات اللي عليها علامة هنا هتحل محل ده. لو قلت لأ، هيفضل زي ما هو. | You already share your record from {clinics} with this doctor, until {date}. If you agree, the clinics ticked here replace that. If you say no, it stays as it is. |
| Patient: buttons | أوافق · لأ | I agree · No |
| Patient: warning | وافق بس لو إنت مع الدكتور ده دلوقتي. | Agree only if you are with this doctor now. |
| Patient: a refusal is quiet | لو قلت لأ، الدكتور مش هيتبلّغ. | If you say no, the doctor isn't told. |
| Patient: nothing to share | مفيش عيادات تانية مربوطة بحسابك، فمفيش حاجة تتشارك. | You have no other clinics linked to your account, so there is nothing to share. |
| Patient: the code is no good | الكود ده مش شغّال على الحساب ده. ممكن يكون وقته خلص. اطلب من الدكتور كود جديد. | This code doesn't work for this account. It may have expired. Ask the doctor for a new one. |
| Patient: refused | تمام، مفيش حاجة جديدة اتشاركت. | Fine. Nothing new was shared. |
| Patient: the "no" was not saved | ماوافقتش من هنا، بس معرفناش نسجّل ردك. عشان تتأكد، شوف مين يقدر يشوف ملفك. | You didn't agree here, but we couldn't save your answer. To be sure, see who can see your record. |
| Patient: not known | النت قطع، ومش عارفين موافقتك اتسجّلت ولا لأ. | The connection dropped, and we don't know whether your answer was saved. |
| Patient: check | شوف مين يقدر يشوف ملفك | See who can see your record |
| Page | مين يقدر يشوف ملفي | Who can see my record |
| Stop | وقّف | Stop |
| Opened | اتفتح {n} مرات: {times} · لسه ماتفتحش | Opened {n} times: {times} · Not opened yet |
| Ended because | خلص وقته · إنت وقّفته · اتبدل بواحد أحدث · وقف | Time ran out · You stopped it · Replaced by a newer one · Stopped |
| Nobody | محدش يقدر يشوف ملفك من عياداتك التانية دلوقتي. | Nobody can see your record from your other clinics now. |
| `VIEW_SHARED_RECORD`, patient's log | فتح ملفك من عياداتك التانية | Opened your record from your other clinics |
| `VIEW_SHARED_RECORD`, clinic's log | فتح ملف المريض من عياداته التانية | Opened the patient's record from other clinics |
| Panel: what it is | المريض بيوافق من موبايله، وبتشوف زياراته والحساسية المكتوبة عند عياداته التانية لمدة 24 ساعة. قراية بس. | The patient agrees on their phone, and you can read their visits and allergies from their other clinics for 24 hours. Reading only. |
| No answer while it waits | مش قادرين نوصل للسيرفر. بنجرّب تاني… | We can't reach the server. Trying again… |
| The code was not drawn | الكود ماترسمش. اقفل الشاشة دي وجرّب تاني. | The code couldn't be drawn. Close this window and try again. |
| Too many codes | عملت أكواد كتير في آخر ساعة. جرّب تاني بعدين. | You've made many codes in the last hour. Try again later. |
| Too many records | فتحت ملفات كتير في وقت قصير. استنى 10 دقايق وجرّب تاني. | You've opened many records in a short time. Wait 10 minutes and try again. |
| Open again | افتحه تاني | Open it again |
| No clinic left | مفيش عيادات باقية في اللي المريض شاركه. | No clinic is left in what the patient shared. |
| No visits | مفيش زيارات تتعرض من العيادة دي. ده مش معناه إن مكانش فيه. | No visits to show from this clinic. That doesn't mean there were none. |
| Patient: sign in | ادخل عشان ترد على الدكتور | Sign in to answer the doctor |
| Patient: no code in the address | الصفحة دي بتفتح من الكود اللي على شاشة الدكتور بس. صوّره تاني. | This page opens only from the code on the doctor's screen. Scan it again. |
| Patient: what is seen | هيشوف: زياراتك بملاحظات الدكاترة وأي بلاغ منك عنها ورد العيادة عليه، والحساسية عندك. قراية بس. | They will see your visits with the doctors' notes, anything you reported about them and the clinic's answer, and your allergies. They can only read. |
| Patient: the mark on the text | نص مؤقت، مستني صياغة المحامي | Temporary text, waiting for the lawyer's wording |
| Patient: agreed | تمام. {doctor} يقدر يقرا ملفك لحد {date}. | Done. {doctor} can read your record until {date}. |
| Patient: another account | ادخل بحساب تاني | Sign in with another account |
| Patient: the text changed | النص اتغيّر من ساعة ما فتحته. اقراه تاني قبل ما ترد. | The text has changed since you opened it. Read it again before you answer. |
| Patient: a clinic went | عياداتك اتغيّرت من ساعة ما فتحت الصفحة دي. راجعها تاني قبل ما ترد. | Your clinics have changed since you opened this page. Check them again before you answer. |
| Stopped | وقفت. {doctor} مش هيقدر يفتح ملفك تاني. | Stopped. {doctor} can no longer open your record. |
| Stop got no answer | مش متأكدين إنها وقفت. دوس «وقّف» تاني. | We can't tell whether it stopped. Press Stop again. |
| On "Who opened my record" | الدكتور اللي وافقت له في عيادة مش مربوطة بحسابك هتلاقيه في {page}. | A doctor you agreed to at a clinic that isn't linked to your account is in {page}. |
| Trial banner | تجربة. بيانات وهمية بس. | Trial. Made-up data only. |

The consent text, version `draft-2`. **Temporary, waiting for the lawyer's wording.** `draft-1`, from before the screens,
didn't name the patient's own reports and the clinics' answers, although they are shown (the owner's decision, 1 January 2027):

> أوافق إن {doctor} في {clinic} يقرا اللي مكتوب عني في العيادات اللي اخترتها فوق: زياراتي بملاحظات الدكاترة، وأي بلاغ مني عنها ورد العيادة عليه، والحساسية المسجّلة ليا. ده لحد {time}. القراية بس، من غير تعديل. وأقدر أوقف ده في أي وقت من صفحة «مين يقدر يشوف ملفي».

> I agree that {doctor} at {clinic} may read what the clinics I chose above wrote about me: my visits with the doctors' notes, anything I reported about a visit and the clinic's answer, and my allergies. This is until {time}. Reading only, without changing anything. I can stop this at any time from "Who can see my record".

## API

Under `/api/v1`. All are 404 when the setting is off. All answers are `no-store`.

| Method and path | Who | What |
|---|---|---|
| `POST /patients/{patientId}/record-share/requests` | doctor, verified | 201 `{share_link, expires_at}`. Ends this doctor's earlier request for the file |
| `GET /patients/{patientId}/record-share` | doctor | `{state: NONE \| WAITING \| OPEN, until, new_code_waiting}`, about this doctor only. `new_code_waiting` is there only when a newer code waits beside an open share. No medical data, no log line |
| `GET /patients/{patientId}/record-share/record` | doctor with an open share | `{until, clinics: [{clinic, allergies, visits}]}`. One log line |
| `POST /portal/record-shares/open` | patient | `{token}` → doctor, specialty, clinic, `clinics: [{id, name}]`, `consent: {version, language, text}`, `share_until`, `expires_at`, and `shared_now: {clinics, until}` when this patient already shares with this doctor. Changes nothing |
| `POST /portal/record-shares/agree` | patient | `{token, clinic_ids, consent_version, language}` → 201, the share as in the list |
| `POST /portal/record-shares/refuse` | patient | `{token}` → 204 |
| `GET /portal/record-shares` | patient | Open ones first, then ended ones, newest 50. Each with its clinics and when it was opened (newest 20, and how many in all) |
| `POST /portal/record-shares/{id}/stop` | patient | 204, also when it had already ended. Someone else's is 404 |

- `GET /portal/me` gains `record_sharing: true`, only when the setting isn't off, so that the menu entry shows. When it
  is off the answer is the same as today.
- New codes: `RECORD_SHARE_NOT_FOUND` (404), `RECORD_SHARE_REQUEST_INVALID` (400: expired, used, refused, replaced,
  unknown, or not this account's person), `RECORD_SHARE_CLINICS_CHANGED` (409: a clinic was unlinked since the page
  opened), `RECORD_SHARE_TEXT_CHANGED` (409).
- Codes that exist: `DOCTOR_NOT_VERIFIED` (asking only; on a read it is 404), `PATIENT_NOT_FOUND`,
  `PORTAL_NEEDS_NATIONAL_ID`, `PATIENT_FILE_LINKED`, `RATE_LIMITED`.

## How it is built

A new backend module, `share`, next to `portal` and `visit`, and one new migration, which only adds.

**`V24`:**

| Table | Holds | Changes |
|---|---|---|
| `record_share_request` | clinic, file, doctor's login and its `credential_version`, doctor role, licence decision, token hash, expiry, and when it was used, refused or replaced. At most one open for each doctor and file | Insert and update, like `patient_setup_token` |
| `record_share` | the request (**unique**), account, its `credential_version`, clinic, file, doctor's login and its `credential_version`, role and licence decision, consent version and language, agreed at, ends at | Insert only, by trigger and by grant |
| `record_share_clinic` | the share, the clinic, and the exact `patient_account_link` agreed to | Insert only |
| `record_share_end` | the share (**unique**), `STOPPED` or `REPLACED`, when | Insert only |

The usual conditional `carepath_app` grants, no DELETE. `access_log` doesn't change.

**The one narrow way.** No tenant filter is opened or widened. As in the portal, the reads are native queries in
their own repository, and they return rows, never `Visit` or `Patient` entities. Each of them starts from the same piece
of SQL, "this share is open now for this doctor and this file", written once:

```
record_share s
  JOIN patient_account a   same credential_version, active
  JOIN patient b           the file at clinic B, whose person is still the account's person
  JOIN staff_role r        that role, still ACTIVE and DOCTOR        JOIN app_user, active, same credential_version
  JOIN doctor_licence d    that decision, still VERIFIED             JOIN facility, VERIFIED
WHERE s.patient_id = :file AND s.facility_id = :callersClinic AND s.app_user_id = :caller
  AND s.expires_at > now() AND no row in record_share_end
```

Visits and allergies then go from `record_share_clinic` to a link that is still active, to clinic A's file, and only then to its
rows. An architecture test fails if a query in the module doesn't start there. The portal's own queries aren't touched.
To keep the two from drifting apart, a test compares a share of every clinic with the patient's PDF, visit by visit.

**A read** is one `REPEATABLE READ` transaction: find the open share, write the log line, read. A stop that was saved before
the read began always wins.

**Agreeing** takes the account's lock, then the request's row, checks everything again, writes the share and its
clinics, ends the older share and marks the request as used. Two presses at the same moment give one share, and
`UNIQUE (request)` holds even if the code is wrong.

**How the doctor's screen finds out.** It asks `GET …/record-share` every 3 seconds while the QR is shown and the page
is visible, for 5 minutes at most. No new technology, and it works behind the load balancer on any server.

Approaches considered:

1. **A consent that opens a live, read-only query (chosen).** Nothing is copied, and stopping works on the next request.
2. **Copy the visits into clinic B's file.** Quick to read, but it can't be taken back, and clinic B would hold another clinic's
   record. The prompt rules it out.
3. **A guest portal session on the doctor's screen.** Hardly any backend work, but the doctor would act as the
   patient: the log would say that the patient read it, and the clinic choice and the doctor's checks would be lost.

## How someone could abuse it

| What | Do we stop it? |
|---|---|
| **The doctor sends the QR by WhatsApp to a patient who isn't there** | **Not fully.** The code lasts 5 minutes, and the patient has to sign in, sees the name and clinic, and reads "only if you are with this doctor now". But we can't tell where the patient is. A patient who agrees from home has agreed |
| **A doctor's screen is left open** | Partly. The record closes after 5 minutes without a touch, and each opening is a line the patient sees. Someone who sits down within those 5 minutes reads it. While the doctor's session is open they could also open it again, **under the doctor's name** |
| **The patient agrees from someone else's phone** | If that phone is signed in to its owner's account, the code doesn't work and doesn't show the doctor's name. If the patient signs in there, it works, **and stays signed in** until they sign out. The page shows Sign out after agreeing. Closing the browser isn't enough |
| **The doctor leaves the clinic and the share is still open** | Yes. Their session ends, and the share dies with that role. Inviting them again doesn't bring it back. What they read or wrote down before stays with them |
| Someone who knows the patient's password, or holds their unlocked phone, agrees for them | **No.** The patient sees it on the page and can stop it, but nothing tells them: there is no SMS, and patients' emails aren't checked |
| The doctor presses the patient to agree | **No** system can. "No" is quiet, so the patient can refuse without a scene, and a clinic can be unticked without the doctor knowing |
| The doctor takes a photo, or writes what they read into their own visit | **No.** Writing it into a visit is even normal care. The log shows that they read it |
| Someone photographs the QR in the waiting room | Yes. It works only for the account of that very patient |
| A dishonest clinic makes a portal account in the patient's name, then shares from it | Yes. Such an account holds only that clinic (POR-5), so there is nothing else to share. The list of earlier shares is empty for it too (SHR-11) |
| An administrator of clinic B sets the doctor's password and signs in as the doctor | Yes. The doctor's shares and codes die with the old password (SHR-10) |
| A doctor asks for many patients to learn who has an account | Yes. The answer is the same for all, and requests are limited |
| Clinic B registers someone under another person's national ID, to get that person's record | Yes. The code then works only for that other person's own account |

## Questions for the lawyer

The design works the same for most answers; the last column says what would change. Nothing opens to real patients
before they are answered.

| | Question | What depends on it |
|---|---|---|
| L1 | Is a press of "I agree", signed in to the patient's account, a valid written or electronic consent to share health data? Does it need a password again, a code, or a signature? | One more step before "I agree" |
| L2 | May the clinics be ticked in advance, or must the patient tick each one? | Q3 |
| L3 | Is one consent enough for all the clinics, or one for each clinic? One for each time, or may it stand for longer? | The consent row already names each clinic; the page may need one press for each |
| L4 | Is 24 hours acceptable? Is there a longest time? | Q2 |
| L5 | When the patient stops it, is it enough that nothing more can be read? What about what the doctor has already read, or written in their own visit? | The text, and perhaps a notice to the doctor |
| L6 | Must clinic A agree, or be told? Today it is told nothing (SHR-11). Who answers for the data after it is shared: clinic A, clinic B or CarePath? | A notice to clinic A, and the clinics' contracts |
| L7 | The exact text, in Arabic, and whether the English one also counts. How long do we keep the consent and the log? | The text and its version |
| L8 | May the doctor see the patient's report about a visit, and the other clinic's answer to it? | SHR-6 |
| L9 | Does CarePath itself, or this feature, need a licence or a registration under Law 151/2020 before it opens? | When it opens |

## My calls (open to change)

- The QR has no copy button and no visible link, unlike the portal link: whoever isn't in the room shouldn't get it.
  A doctor can still photograph the screen.
- One request returns the whole shared record with its notes, so one opening is one line in the log. No limit on its length,
  as with the clinic's own history.
- The doctor's request itself isn't in the access log, because it opens nothing. `record_share_request` keeps who asked and when, and no
  screen shows it.
- 5 minutes without a touch, 15 and 60 seconds: fixed in the code, not settings.
- The page with the record has its own address, and only the doctor who holds the share gets anything there.

## Known limits

- The patient needs a portal account with at least one clinic other than clinic B, and has to remember the password.
  Five minutes are short for someone who doesn't.
- A clinic that never gave the patient portal access can't be shared. This is why the fixed sentence is always there.
- If clinic B is suspended and then restored within the 24 hours, an open share works again.
- A patient who sets the password again from a setup link loses the list of earlier shares. The lines stay in the clinics' logs.
- A doctor who gets a new password has to ask again.
- Nobody tells the patient that a share was opened. They see it when they look.
- **The demo.** The patient's session cookie is only sent over https, and the local setup listens on the laptop alone. On a
  phone over plain http the patient signs in after each scan. Step 2 brings exact steps for the laptop and the phone, tried first.

## Tests

Everything the prompt lists, each written first and seen failing, and besides those:

- The doctor's state answer is byte for byte the same for refused, wrong person, no account and never scanned.
- The wrong account opens the code, and then the right patient still can.
- The code is agreed to while the licence is withdrawn, the role ends, the clinic is unlinked, or a setup finishes:
  either no share, or one that can't be read.
- A doctor who is invited again, a licence verified again, and a clinic linked again don't revive an old share.
- A share of every clinic equals the patient's PDF without clinic B, reports included.
- `trial`, `on` with a draft text, and an unknown value of the setting, at startup.
- `VIEW_SHARED_RECORD` in the patient's log when clinic B is linked, and in clinic B's administrator's log.
- Migration `V24` on a database with data, and as the app's own user: no update or delete on the append-only tables.
- The rules in `CLAUDE.md`: contract, `AuthorizationCoverageTest`, `EndpointRules`, grants, `deploy/check/journey.py`.

## In two pull requests

1. **Backend**, with the setting off. This design, the plan, D32 and the B6 row in the roadmap, and `docs/LATER.md` go with it.
2. **The screens**, `journey.py` with two clinics, the screenshots and the demo steps. `journey.py` runs with the
   setting on `trial`, because it uses made-up people.
