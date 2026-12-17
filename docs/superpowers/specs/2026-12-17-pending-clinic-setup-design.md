# Pending clinic setup — design

Disadvantage #4: a new clinic waits on the platform team. Until the operator verifies a
clinic, nobody from it can do anything. The owner (the clinic's first admin) only learns
this after choosing a password, and cannot get ready while the review runs.

## Intent

Let the owner set up while their clinic is PENDING (sign in and invite the team) so the
clinic is ready on the day it is verified, without letting an unchecked clinic near
patient data. The verification gate stays the protection; it gets one narrow, tested
opening for setup.

## Goals

1. **The owner joins early.** While the clinic is PENDING, an invite that grants the ADMIN
   role can be accepted, and a user with an active ADMIN role at the clinic can sign in
   and refresh. Everyone else gets today's 403.
2. **Setup actions only.** For a PENDING clinic the per-request gate allows a fixed list of
   endpoints (below) and refuses everything else with today's `403 FACILITY_NOT_VERIFIED`.
   The caller must still pass each endpoint's own role rule.
3. **The team waits.** Invites created while PENDING are issued as today, but accepting
   one that grants no ADMIN role is refused until the clinic is verified (today's 403; the claim rolls back, so the
   link keeps working). Staff who are not clinic admins cannot sign in while PENDING.
4. **No dead links after a slow review.** When the operator verifies a clinic, every open
   invite of that clinic expires no sooner than one invite lifetime (72 h) after the
   verification.
5. **The owner knows where they stand.** A new `GET /api/v1/clinic/status` returns the
   clinic's `verification_status` and `created_at`. The staff app, for a PENDING clinic,
   shows a banner ("Your clinic is waiting for review since {date}. Invite your team now:
   they can join, and patients open, once it is verified.") and offers only the Team
   screen; patient pages show the same waiting message.
6. **The owner can find their clinic to sign in again.** The staff sign-in clinic search
   also lists PENDING clinics, tagged "waiting for review" (the result gains
   `verification_status`). Only their clinic admins can sign in.
7. **Verification opens everything at once.** The gate re-reads the status on every
   request (as today), so the owner's session gets full access on its next request.

### The setup list (PENDING only)

| Endpoint | Why |
|---|---|
| `GET /api/v1/clinic/status` (new) | the banner |
| `GET /api/v1/clinic/staff` | team list |
| `GET /api/v1/clinic/staff/pending` | open invites |
| `POST /api/v1/clinic/staff/{roleId}/cancel` | take back an invite |
| `POST /api/v1/users/invite` | invite a team member |
| `POST /api/v1/users/{id}/invite` | new link for an invite |
| `GET /api/v1/users/{id}` | the signed-in profile |

`/api/v1/auth/*` is not tenant-bound and keeps its own rules (goal 1).

## Non-goals

- Sending invites or "you're verified" messages by SMS or email (disadvantage #2).
- Editing clinic details (name, licence, phone, address).
- Anything clinical while PENDING, including for an owner who is also a doctor.
- Revoking active staff while PENDING (only the owner is active then).
- Operator queue changes (wait times, oldest first).

## Anti-goals

- Any patient endpoint, present or future, reachable by a PENDING clinic. A new endpoint is
  refused unless someone adds it to the setup list on purpose.
- REJECTED or SUSPENDED clinics gaining anything: they stay fully locked, as today.
- Public search showing more of a PENDING clinic than its name, type, address and the tag.

## Approaches

- **A. Setup mode in the current sign-in (chosen by the user).** The gate that already runs
  on every request lets a PENDING clinic through to the setup list only. One session; full
  access the moment the clinic is verified. The safety rests on the list, so a test walks
  every registered endpoint as a PENDING clinic admin and expects 403 outside the list.
- B. A separate, limited setup sign-in, replaced by a full one after verification. Two
  layers instead of one, but more work and a second sign-in for the owner.
- C. Password only: accept the invite early, no sign-in until verified. Smallest, but the
  owner still cannot invite anyone.

## Constraints

- Deny by default: the setup list is an explicit allowlist of method + path patterns, kept
  next to the gate, never a denylist.
- The gate keeps re-reading the status by primary key with no cache.
- Same error code and message as today for every refusal (`FACILITY_NOT_VERIFIED`).
- Flyway for any schema change (none expected); `/api/v1`; DTOs only; no national ID.
- Arabic and English strings; CSP stays `'self'`.

## Decided by the user

- Owners can set up before verification (rather than only a clearer wait).
- Approach A.

## My calls (please check)

- **Who counts as the owner:** anyone holding the clinic's ADMIN role, which in practice
  is the first admin; a co-admin the owner invites can join early too. A doctor, nurse or
  receptionist invited while PENDING cannot join or sign in until verification. An owner
  who is also a doctor signs in, but only the setup list answers.
- **Search lists PENDING clinics** (goal 6) so the owner can sign in again on another
  device. The cost: anyone can see that a clinic is waiting for review.
- **Invite expiry is extended at verification** (goal 4) inside the verify transaction,
  rather than stopping the clock while PENDING.
- **Rejection** ends the owner's access on their next request, with the existing
  "not verified" message; nothing is deleted.

## Left to the builder

- Matching paths: Spring's `PathPattern` against the servlet path, or a request matcher.
- How the staff app routes a PENDING session to the Team screen.
- Where `GET /api/v1/clinic/status` lives (a small controller under `web`).
