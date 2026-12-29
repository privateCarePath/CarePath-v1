# Appointments Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** A clinic books patients and runs its day from one list, the Today page.

**Architecture:** One tenant-scoped table with a counter row per doctor and day. A service checks who may reach a
list and which step may follow which. A visit closes its appointment in the visit's own transaction. One React page polls the list.

**Tech Stack:** Java 21, Spring Boot 4, PostgreSQL 16, Flyway, React 18, TypeScript. No new dependency.

**Spec:** `docs/superpowers/specs/2026-12-29-appointments-design.md`

## Global Constraints

- `CLAUDE.md` applies in full: 404 for another clinic, no national ID anywhere, DTOs with `@Valid` and size limits,
  conditional `carepath_app` grants without DELETE, copy in `ar` and `en`, CSP `'self'`.
- Name 2 to 200 characters, note at most 300, both `@NoLongNumber`; mobile `01[0125][0-9]{8}`; 200 numbers a day.
- The clinic's day is `(Cairo local time - 5 hours).toLocalDate()`.
- States: `BOOKED, WAITING, WITH_DOCTOR, DONE, CANCELLED, NO_SHOW`. The open ones are the first three.

## Review Focus

1. Two desks book at the same moment: two different numbers, no error. (Task 2)
2. Two desks change the same appointment: the second is told, and nothing is overwritten. (Task 2)
3. A clinic that works past midnight: the list, arrivals and visits stay on the evening's day. (Tasks 1, 3)
4. A doctor asks for a colleague's list or appointment by id: 404, and nothing changes. (Task 2)
5. The list refreshes all day: the access log gets one row per patient, not hundreds. (Task 2)

---

### Task 1: The table, the day and the steps

**Files:** Create `V22__appointments.sql`, `appointment/{Appointment,AppointmentStatus,ClinicDay,AppointmentNumbers}.java`,
`repository/AppointmentRepository.java`. Test `migration/V22AppointmentsIT`, `appointment/{ClinicDayTest,AppointmentStatusTest}`.

**Interfaces, produces:** `ClinicDay.today()`, `ClinicDay.of(OffsetDateTime)`, `ClinicDay.startOf(LocalDate)`;
`AppointmentStatus.canBecome(AppointmentStatus)`, `.isOpen()`; `AppointmentNumbers.next(facilityId, doctorId, day)`.

- [x] Write the tests: 04:59 is yesterday and 05:00 is today, in winter and summer time; the table of APT-6, every pair;
      the database refuses a DELETE, another clinic's doctor or patient, a row with both a file and a name, a waiting row
      without a file, a repeated number, and a second open row of one patient. Run them: they fail.
- [x] Write the migration and the classes. Run them and `AppRoleGrantsIT`: they pass. Commit.

### Task 2: The endpoints

**Files:** Create `appointment/{AppointmentService,AppointmentViews}.java`, `web/AppointmentController.java`,
`web/dto/{BookAppointmentRequest,AppointmentStatusRequest,MoveAppointmentRequest,AppointmentResponse,AppointmentDayResponse,AppointmentDoctorResponse}.java`.
Modify `DomainError`, `AuditAction`, `PatientActivity`, `AccessLogRepository`, `StaffRoleRepository`,
`ApiContract` (a `time` scalar), `EndpointRules`, `ClinicWorld`, `AuthorizationCoverageTest`, `LogPrivacyIT`, and the log's
wording in `messages.ts`, `AccessLogPage.tsx`, `PortalAccessLog.tsx`. Test `web/AppointmentIT`.

**Interfaces, produces:** the five endpoints of the spec, and the codes `APPOINTMENT_NOT_FOUND`,
`APPOINTMENT_DOCTOR_NOT_FOUND`, `APPOINTMENT_CHANGED`, `APPOINTMENT_STEP_INVALID`, `APPOINTMENT_EXISTS`,
`APPOINTMENT_DAY_INVALID`, `APPOINTMENT_NOT_TODAY`, `APPOINTMENT_LIST_FULL`, `APPOINTMENT_NEEDS_FILE`, `DESK_GRANT_REQUIRED`.

- [x] Write `AppointmentIT`, one test or more for each of APT-1 to 6 and 8 to 13. Run it: it fails.
- [x] Write the service, the controller and the records. Run it with `EveryEndpointNegativeIT`, `LogPrivacyIT`,
      `AuthorizationCoverageTest`: they pass. Regenerate the contract. Commit.

### Task 3: The visit closes the appointment

**Files:** Create `appointment/AppointmentVisits.java`. Modify `visit/VisitService.java`. Test `web/AppointmentVisitIT`.

**Interfaces, consumes:** `ClinicDay.of`. **Produces:** `AppointmentVisits.recorded(Patient file, long doctorId, OffsetDateTime at)`.

- [x] Test: Waiting, With doctor and Booked become Done; another doctor's, another day's and a cancelled one don't; a visit
      dated yesterday closes yesterday's; a linked emergency file counts. Fail, write, pass, commit.

### Task 4: The Today page

**Files:** Create `frontend/src/api/appointments.ts`, `frontend/src/screens/today/{TodayPage,BookDialog,MoveDialog,useDay,shared}.*`,
`today.test.tsx`. Modify `App.tsx`, `StaffHome.tsx`, `StaffLayout.tsx`, `NewPatientDialog.tsx` (an `onPatient` callback),
`DuplicateNotice.tsx`, `Icons.tsx`, `messages.ts`, `admin.css`, and the tests that name the landing page.

- [x] Test: the list and its buttons for each state; booking with a file and without; arrival that registers, and one that finds
      the file; a refused step reads the list again; a failed refresh keeps the list and says it is old; a doctor sees no picker;
      both languages. Fail, write, pass.
- [x] Look at it in a browser, right to left and left to right, wide and narrow. Commit.

### Task 5: Documents and the whole suite

- [x] `journey.py`, `README.md`, `docs/LATER.md`, the roadmap (D30, B8).
- [x] `mvn -q verify`; the frontend's four commands. Push, draft PR, fresh review, fix, list the findings.
