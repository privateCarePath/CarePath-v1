# Remove a person in one step (disadvantage #5)

## Why

Removing a staff member is one server call per role, looped in the browser. A
failure partway leaves the person half removed (say Admin kept, Doctor gone),
and the "the clinic must keep an admin" check before the first call runs only
in the browser. When two admins remove each other at the same moment, the
server's per-role lock keeps one admin, but the winner can lose their other
roles and the loser's screen fails halfway. A removed person's open invite for
another role also stays live: accepting it later brings them back.

Goal: removing a person is all or nothing, and no sequence of clicks by any
number of admins leaves a clinic without an active admin or a person half
removed.

## Goals

1. One server action removes a person from the caller's clinic: every ACTIVE
   grant becomes REJECTED with the given reason, and every PENDING grant is
   cancelled with its open invite link, in one transaction.
2. It refuses with `409 LAST_ADMIN` and changes nothing when the person holds
   ADMIN and no other active admin would remain.
3. Two admins removing each other at once: exactly one removal succeeds, the
   other gets `LAST_ADMIN`, and nobody is left half removed.
4. The Remove dialog calls it once. The "partly removed" message goes away.
5. Their sessions stop on the next request, and they get one email, not one per
   role.

## Non-goals

- Removing a single role from a person (no screen does it today). The existing
  per-role `POST /api/v1/clinic/staff/{roleId}/revoke` stays as it is for API
  compatibility.
- Changing who may remove (ADMIN only) or the reasons the dialog offers.
- Anything about a PENDING clinic: removal stays outside its setup list.

## Approaches

- **A. One "remove person" action on the server (chosen).** One transaction
  under the clinic's row lock, the last-admin check done for the person. Costs
  one new endpoint.
- **B. A batch revoke taking a list of grant IDs.** Also atomic, but the client
  still decides what "the person" is, and a stale list can miss a role or an
  invite added a moment earlier.
- **C. Keep the loop and undo on failure.** Undo is more requests that can fail
  too, and it never fixes the race.

The user approved A, with the open invite cancelled as part of the removal.

## Design

- `POST /api/v1/clinic/staff/people/{personId}/remove`, body `{ "reason" }`
  (same rules as revoke: required, at most 2000 characters), `204`.
  `@PreAuthorize("hasRole('ADMIN')")`, tenant from the principal.
- `ClinicStaffService.removePerson(long personId, String reason)`:
  1. Lock the clinic row (`facilities.lockById`), as revoke does.
  2. Read the person's ACTIVE and PENDING grants in this clinic. None of either:
     `404 STAFF_ROLE_NOT_FOUND` (also another clinic's person). PENDING only:
     `409 STAFF_ROLE_NOT_ACTIVE` (they are an invite, not staff: cancel it on
     the Invites tab).
  3. If an ACTIVE grant is ADMIN and `countOtherActiveAdmins(clinic, thatGrant)`
     is 0: `409 LAST_ADMIN`, nothing changed.
  4. Revoke each ACTIVE grant (`revokeActive`), cancel each PENDING grant
     (`cancelPending`), supersede the person's open invite. Any conditional
     update that matches nothing rolls the whole action back with
     `409 STAFF_ROLE_NOT_ACTIVE`.
  5. After commit: evict each of their logins' session state, one email.
- Frontend: `clinicAdminApi.removePerson(personId, reason)`; the dialog calls
  it once; LAST_ADMIN, changed-meanwhile and generic errors are explained; the
  browser-side last-admin pre-check goes (the server is the one source of truth).
  The `staffAdmin.remove.partial` string goes.

## My calls

- Keyed by `personId`, not `userId`: a grant may have no login yet, and the
  roster already carries `person_id`.
- A person with only PENDING grants is refused here: the Invites tab cancels
  invites.
- The per-role revoke stays, untouched.

## Left to the builder

Test layout, names, and the exact log and email wording.
