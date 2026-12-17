# Clinic verification checks — design

**Status:** approved 2026-12-17 ("okay go" on the proposal below).
**Closes:** disadvantage #3 of the 2026-12-17 review — clinic verification is manual and
only the browser enforces it, a licence number can be used by two clinics, and the clinic
phone (and licence) are optional on the server.

## Intent

A fake or duplicate clinic should not reach VERIFIED because the platform operator was in
a hurry. Egypt's Ministry of Health offers no public licence-lookup API we know of, so the
check stays manual; what changes is that the server enforces and records it.

## Goals

1. Adding a clinic requires a licence number and a clinic phone, on the server and in the form.
2. Licence numbers are stored as typed but trimmed, with Arabic-Indic (٠–٩) and Persian
   (۰–۹) digits as ASCII, and compared by one key that also drops spaces and dashes and
   ignores case, so two spellings of one number are the same licence. (Amended while
   planning: storing the key itself would show Ministry numbers without their dashes.)
3. A second clinic with a licence number that a PENDING, VERIFIED or SUSPENDED clinic
   already holds is refused (`409 FACILITY_LICENSE_EXISTS`, naming that clinic). A REJECTED
   clinic does not block: a rejected clinic is added again. A database rule backs this up
   for two operators adding at once.
4. Verifying a PENDING clinic sends the three checklist confirmations (licence checked with
   the Ministry, owner reached on the clinic phone, address confirmed). Without all three
   the server refuses (`400 VERIFICATION_CHECKS_REQUIRED`); with them it stores them on the
   VERIFY history row, with who and when (already recorded).
5. A PENDING clinic with no licence or no phone (added before this change) cannot be
   verified (`422 FACILITY_DETAILS_INCOMPLETE`).

## Non-goals

- An automatic licence check against the Ministry.
- Editing a clinic's details after it is added (a clinic with missing details is rejected
  and added again; pre-production, so no data is stranded).
- Duplicate checks on the clinic phone or address.
- SMS or email (disadvantage #2, before production).

## Anti-goals

- Two clinics that are not rejected sharing one licence, by any path (two tabs, two operators).
- A verify that the server accepts without the three confirmations.
- Two spellings of one licence number treated as two licences.

## Approaches

1. **Block a duplicate licence (chosen).** Refuse at onboarding, with a partial unique
   index as the backstop. Safe because only the platform operator adds clinics: a fake
   clinic holding a number is rejected first, then the real one is added.
2. **Warn on the review page.** More flexible, but nothing stops two verified clinics with
   one licence.

## Decisions

- Reinstating a SUSPENDED clinic (also `POST …/verify`) needs no checklist: it was verified
   once, and the suspension history says why it stopped. The checks apply only from PENDING.
- The confirmations travel as `{"checks": ["LICENCE", "PHONE", "ADDRESS"]}`; the VERIFY
   history row's reason holds them as `checks:LICENCE,PHONE,ADDRESS`, which the review page
   shows as the three translated lines.
- The 409 body adds one field, `existing: {id, name, status}`, so the form can say which
   clinic holds the number and link to its review page (platform realm only).
- Existing licence values are trimmed and their digits converted by the migration; if two non-rejected clinics then
   share one, the migration fails loudly rather than guess (dev data only today).

## Left to the builder

Validation limits beyond "required, at most 100 characters after normalisation", the
exact error copy (Arabic and English), and where the shared normaliser lives.
