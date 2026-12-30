# The Day's Queue (B8a) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A clinic without bookings runs its day from Today: a walk-in gets a number in one step, "Next" calls one patient, and every step keeps who did it and when.

**Architecture:** The `appointment` row keeps the current state. A new append-only `appointment_event` holds each step; one pure class reads the times, "without a visit" and the next patient from it. Two new endpoints; the rest is new checks in `AppointmentService`.

**Tech Stack:** Java 21, Spring Boot 4.2, PostgreSQL 16; React 18 + TypeScript + Vitest. No new dependency.

**Spec:** `docs/superpowers/specs/2026-12-29-today-queue-design.md`

## Global Constraints

- Rules QUE-1 to QUE-11 bind every task. `V23` only adds; the version of the app before it must run on the new database.
- New codes, all 409: `APPOINTMENT_NONE_WAITING`, `APPOINTMENT_DOCTOR_BUSY`, `APPOINTMENT_ELSEWHERE`, `APPOINTMENT_DOCTOR_UNVERIFIED`.
- Locks in one order: the clinic's file numbers, the doctor's day, the appointment. Nothing is read into the session before its lock.
- `RecordVisitRequest` and the visit tests don't change. No new `AuditAction`.
- Stop and tell the owner if visits or the access log would change meaning, an answer would need medical data, the migration isn't additive, or a test would have to be skipped.

## Review Focus

1. A patient sent back to the list and "Next": others who wait come first, and the page names the same patient that the button calls. (Task 3)
2. A doctor writes the visit after somebody pressed Done: the turn stops saying "without a visit". (Task 2)
3. The version before this one wrote rows without events, or closed a turn while a rollback ran: the list still opens, without times. (Tasks 1 and 3)
4. A doctor's licence is withdrawn with patients waiting: every turn can still be closed or moved. (Task 3)
5. Reception reads a list: nothing in the answer says whether a visit was written. (Task 2)

---

## Pull request 1: the server

### Task 1: The history

**Files:** `V23__appointment_events.sql`; `appointment/AppointmentEvent.java`, `AppointmentHistory.java`; `repository/AppointmentEventRepository.java`. Tests: `V23AppointmentEventsIT`, `AppointmentHistoryTest`.

**Produces:**
- `new AppointmentEvent(Appointment now, AppointmentStatus from, Long visitId, long by)`; `from` null for the booking.
- `AppointmentHistory.of(AppointmentStatus now, List<AppointmentEvent> oldestFirst)` → `record AppointmentHistory(OffsetDateTime arrivedAt, OffsetDateTime calledAt, OffsetDateTime endedAt, Boolean withoutVisit, Long sentBack)`; `static Optional<Appointment> next(List<Appointment> rows, Map<Long, AppointmentHistory>)`.

- [x] Failing tests: rows take no `UPDATE` or `DELETE`, as owner and as `carepath_app`; another clinic's appointment, doctor or visit is refused; a visit closes one turn; only Done names a visit. The history: arrival, call and end; back to Booked forgets them; sent back keeps the arrival; Done undone; Done, then its visit; nothing written before.
- [x] The migration, the entity, the class. Green. Commit.

### Task 2: Every step writes its event, and the visit is linked

**Files:** `AppointmentService`, `AppointmentVisits`, `AppointmentViews`, `VisitService` (passes the visit's id), `AppointmentResponse` (`arrived_at`, `called_at`, `ended_at`, `without_visit`), `AccessLogWriter`. Tests: `TodayQueueIT`, `AppointmentVisitIT` unchanged.

- [x] Failing tests: who and when for booking, steps and moves; a visit links itself, also after Done; a visit that fails writes nothing; a correction, yesterday's visit and another doctor's leave the turn; `without_visit` only for the doctor on their own list; two reads at once write one log line.
- [x] Implement. Green. Commit.

### Task 3: Walk-ins, Next, one inside, the licence

**Files:** `AppointmentStatus`, `AppointmentNumbers.hold`, `AppointmentService.arrive` and `callNext`, `AppointmentController`, `ArrivalRequest(@NotNull Long doctorId, @NotNull Long patientId)`, `CallNextRequest(@NotNull Long doctorId)`, `AppointmentDayResponse.next`, `DomainError`; the words for the new codes in `shared.ts` and `messages.ts`. Tests: `TodayQueueIT`, `AppointmentStatusTest`, `today.test.tsx`.

- [x] Failing tests: the spec's "Tests that matter", and Review Focus 1, 3 and 4.
- [x] Implement. Green. Commit.

### Task 4: The rules around it

- [x] `AuthorizationCoverageTest`, `EndpointRules`, `LogPrivacyIT`, `deploy/check/journey.py`, the contract, the README. Both full suites. Commit, push, draft pull request.
- [x] The fresh review; its findings dealt with. **Stop: the owner looks at the results.**

## Pull request 2: the page (after the owner's yes)

### Task 5: Reception and the doctor on Today

- [x] **Patient arrived**, with the number in large type; **With you now** and **Next patient**; the four counts; Left and "without a visit"; every 20 seconds; the time of an old list; the line under the note. A test for each state: loading, empty, a read that fails after one that worked, someone was first, licence not verified. Both languages and directions, phone first.
- [x] `journey.py`: the whole day. README. Screenshots, and steps for the owner to try it.
- [ ] The fresh review; its findings dealt with. **Stop: the owner looks at the results.**
