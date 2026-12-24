# Forgot password, by email: design

The owner approved this on 2026-12-24, with email through Resend, and then the plan. The plan changed one
point, for safety: an email is confirmed with a **code typed while signed in**, not with a link (see "Why a
code").

## Why

A clinic with one administrator who forgot their password is stuck: only another administrator can make
a password link. Staff should be able to help themselves, without giving a stranger a way in.

## What people see

- **Confirming, once.** After sign-in, a strip on every staff page says that the email isn't confirmed.
  Its link opens My account. There they press "Send me a code", and type the 6 digits that arrive.
- **Forgetting.** The staff sign-in page has "Forgot your password?". They choose the clinic, type their
  email, and always get the same answer. If that email is confirmed, a link arrives.
- **The link** opens a page to choose a new password. It works once, for one hour. After it they sign in
  with the new password; every other session of theirs has ended.
- **Email not set up on the server:** no strip, no "Forgot your password?". The sign-in page says to ask
  an administrator, as today.

## Rules

- **SER-1.** Only a confirmed email gets a reset link. Emails are typed by an administrator and were never
  checked, so a mistyped one would hand a stranger the account.
- **SER-2.** A code is 6 digits, lasts 15 minutes, and dies after 5 wrong tries or when a new one is sent.
  A login gets 3 codes an hour. Only a hash made for passwords (bcrypt) is stored.
- **SER-3.** Asking for a reset answers 202 with the same body, whatever the email is. The lookup and the
  sending happen after the answer, so its time says nothing either.
- **SER-4.** A link goes out only if the login is active, its email is confirmed, it holds an active role,
  and its clinic lets it sign in today.
- **SER-5.** A link holds a 256-bit token in the part of the address after `#`, which browsers never send
  to a server. Only its SHA-256 is stored.
- **SER-6.** A link remembers the password version it was made for. Any new password, however it was set,
  ends every reset link made before it. Asking twice gives two links that both work until one is used, so
  a stranger who keeps asking can't kill the real one. A link an administrator made is not touched.
- **SER-7.** Using a link sets the password, ends every session of that login, closes an administrator's
  open password link, and clears a sign-in lock, in one transaction. It gives no session. The same request signs out
  whoever is signed in on that browser.
- **SER-8.** Limits: 10 requests in 10 minutes per address, and 3 an hour per clinic and email, counted
  the same for an email nobody has. The robot check (Turnstile) covers both public forms,
  and runs before the clinic-and-email count: a request that fails it spends nobody's allowance.
- **SER-9.** Emails hold the clinic's name and a code or a link. No patient data, no name, no role. Codes,
  links and addresses are never logged.
- **SER-10.** Sending has a 5-second limit. If a code can't be sent, the page says so. If a reset link
  can't be sent, only the server's log knows, by login number.

## Why a code

If the address was mistyped, a stranger gets the confirming message. With a link they could press it,
confirm the wrong address, and then reset the password. A code is useless to them, because it has to be
typed by the person who is signed in. It also works when the email is read on another device.

## Approaches

| | For | Against |
|---|---|---|
| **Email, address confirmed first (chosen)** | Free, safe with mistyped addresses | Each person confirms once |
| Email without confirming | Nothing to do beforehand | A typing mistake gives a stranger the account |
| SMS | Everyone has a phone | About $0.40 a message, a registered sender name, and staff phone numbers we don't have |
| The operator makes the link | No provider | The owner must be reachable, and must be sure who is calling |

## Email

- One interface, `MailSender`, with two versions: Resend over HTTPS, and one that only logs that it would
  send. Another provider means one new class.
- Settings: `RESEND_API_KEY` and `MAIL_FROM`. Without the key, email is off. A key without a sender
  stops the server from starting.
- Free plan: 100 emails a day and 3,000 a month. Past that, Resend refuses and nothing is sent.
- The owner opens the account, proves the domain with DNS records, and puts the key on the server. Click
  and open tracking stay off: tracking would rewrite the link.
- Resend sees staff email addresses and clinic names. That belongs in the legal review of Law 151/2020.

## Wording

| Key | English | Arabic |
|---|---|---|
| strip | Confirm your email so you can reset your password if you forget it. | أكّد إيميلك عشان تقدر ترجّع كلمة المرور لو نسيتها. |
| strip link | Confirm it | أكّده |
| panel title | Confirm your email | تأكيد الإيميل |
| panel text | We'll send a 6-digit code to {email}. | هنبعت كود من 6 أرقام على {email}. |
| send | Send me a code | ابعتلي الكود |
| send again | Send a new code | ابعت كود جديد |
| code label | Code from the email | الكود اللي في الإيميل |
| confirm | Confirm | أكّد |
| confirmed | Your email is confirmed. | إيميلك اتأكّد. |
| wrong code | That code is wrong or has expired. | الكود غلط أو انتهى. |
| not sent | The email couldn't be sent. Try again in a few minutes. | الإيميل ماتبعتش. جرّب تاني بعد شوية. |
| too many codes | Too many codes. Try again in an hour. | طلبت أكواد كتير. جرّب تاني بعد ساعة. |
| wrong address | Not your email? Ask your clinic's admin to invite you with the right one. | ده مش إيميلك؟ اطلب من مسؤول العيادة يدعوك بالإيميل الصح. |
| sign-in link | Forgot your password? | نسيت كلمة المرور؟ |
| forgot title | Forgot your password? | نسيت كلمة المرور؟ |
| forgot button | Send me a link | ابعتلي رابط |
| forgot answer | If this email is confirmed, we sent it a link. It works for one hour. | لو الإيميل ده متأكّد، بعتنا عليه رابط. الرابط شغال لمدة ساعة. |
| forgot help | Nothing arrived? Look in spam, or ask your clinic's admin for a link. | ماوصلش حاجة؟ بص في الـ spam، أو اطلب رابط من مسؤول العيادة. |
| forgot too many | Too many requests. Try again in an hour. | طلبات كتير. جرّب تاني بعد ساعة. |
| reset link dead | This link no longer works. Ask for a new one. | الرابط ده مبقاش شغال. اطلب رابط جديد. |
| email subject, code | Your CarePath code | كود CarePath بتاعك |
| email subject, link | Choose a new CarePath password | اختار كلمة مرور جديدة لـ CarePath |
| email end | If you didn't ask for this, ignore it. Don't share it with anyone. | لو ماطلبتش ده، تجاهله. ومتبعتوش لحد. |

Each email carries both languages, Arabic first: the server doesn't know which one a person reads.

## Left out

- **An administrator who forgets before confirming** is still stuck if they are the only one.
- Invites and an administrator's links are still handed over by hand, not emailed.
- Changing an email. Patients: a doctor's link stays their way back (D19). The operator's own password.
- An email that says "your password was changed".
