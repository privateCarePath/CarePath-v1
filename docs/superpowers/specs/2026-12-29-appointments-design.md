# Appointments and the Today page: design

**Date:** 2026-12-29 · **Roadmap:** B8, decision D30 · **Approved by the owner:** 2026-12-29, in chat

## Why

Today a clinic opens CarePath only when a doctor writes up a visit. Reception still runs the day on paper. A
list of who is booked, who has arrived and who is with the doctor gives the clinic a reason to keep CarePath open all day.

## Goals

- Reception books by phone in a few seconds, without the patient's ID.
- Everyone sees the same list for the day, and a doctor goes from it to the patient's file.
- It fits a clinic that works by turn and one that works by the clock.

**Non-goals:** patients booking online, reminders (there is no SMS), payments, doctors' working hours.

**Would be a failure:** a second place to write medical notes; another clinic seeing a name; a national ID
typed into a booking.

## What people see

```
Today · Dr. Mona · Tue 29 Dec         [+ Book]
 1  Ahmed Ali     6:00   With doctor
 2  Sara Hassan   6:20   Waiting       [Call in]
 3  Omar Adel      —     Booked        [Arrived]
```

## Approaches considered

| | Good | Bad |
|---|---|---|
| A number only | How most small clinics work | No use to a clinic with set times |
| A time only | Stops two patients at one time | Wrong for a clinic that works by turn |
| **Both: a number always, a time if wanted** (chosen) | Fits either | Can't stop two patients being given the same time |

## Rules

- **APT-1 Who.** Doctors, nurses and receptionists with an active role. A receptionist or a nurse works with
  every doctor's list. Someone who is only a doctor has their own list: any other appointment is "not found". An
  administrator with none of these jobs has no access.
- **APT-2 Booking.** A doctor, a day, and either a patient's file or a name and an Egyptian mobile. A time and a
  note of up to 300 characters are optional. No ID or phone number in the name or the note.
- **APT-3 The number.** Given when booking: the next one for that doctor and day. Never given twice, also after a
  cancellation or a move. At most 200 for a doctor and day.
- **APT-4 The day.** From today to a year ahead. The clinic's day ends at 05:00 in Cairo, so an evening clinic
  that runs past midnight keeps its list.
- **APT-5 Arrival.** Only on the day itself, and only with a patient's file. A new patient is registered then,
  with their ID; the typed name and mobile are dropped, because the file has them.
  A file chosen by mistake is put right by arriving again with the right one: the turn stays, and both files' logs
  say so.
- **APT-6 Steps.**

  | From | To |
  |---|---|
  | Booked | Waiting, Cancelled, No-show |
  | Waiting | With doctor, Booked (undo), Cancelled |
  | With doctor | Done, Waiting (undo) |
  | No-show | Waiting (came late), Booked (undo) |
  | Cancelled | Booked (undo) |
  | Done | With doctor (undo, on the day itself) |

  Each request says which version of the appointment it saw; every change makes a new one. If somebody changed it
  first, it is refused and the list is read again. The state alone isn't enough: a move leaves it Booked.
  A no-show can't be marked before the day.
- **APT-7 The visit.** When a doctor records a visit, that patient's open appointment with that doctor on the
  visit's day becomes Done. The files linked to the patient's count as the patient's.
- **APT-8 Moving.** To another day, doctor or time. Another day or doctor gives a new number. A waiting patient
  stays waiting if the day stays the same.
- **APT-9 One each.** A patient has one open appointment for a doctor and day. For someone without a file that is
  the same name and mobile. Linked files are one patient.
- **APT-10 Never deleted**, by the database's rules too.
- **APT-11 A doctor who left** can't be booked, but while they have open bookings from today on, their list stays
  in the picker, so that reception can move them.
- **APT-12 The access log.** Booking or changing an appointment writes a row on the patient's file; the visit
  that closes one writes only its own row. Seeing the
  list writes "came up in a list" once for each patient, person and clinic day, however often the page refreshes.
- **APT-13 Phones.** A patient with a file shows the last four digits, as in every list. A booking without a file
  shows the whole mobile: nobody could call them otherwise.

## My calls (not discussed with the owner)

1. Nurses can do what reception does, and a doctor can do all of it on their own list: many clinics have no desk.
2. Clinic staff land on Today after signing in, not on Patients.
3. The day ends at 05:00 (APT-4).
4. "Done" can also be pressed by hand, for a patient who leaves without a visit being written. It can be undone
   the same day (added after the fresh review: a double press marked patients done, with no way back).
5. The list can be ordered by number or by time. The browser remembers the choice.
6. The page reads the list again every 30 seconds while it is on screen.
7. The patient's portal says "Booked or changed your appointment" in its access log, and shows nothing else yet.

## How it is built

- Migration V22: `appointment`, and `appointment_counter` (one row per doctor and day, whose lock makes two
  bookings at once wait for each other).
- Package `com.carepath.appointment`; five endpoints under `/api/v1/appointments`:
  `GET /doctors`, `GET ?doctor_id=&day=`, `POST`, `POST /{id}/status`, `POST /{id}/move`.
- `VisitService.create` tells `AppointmentVisits` about the visit, in the same transaction.
- Frontend: `/staff/today`. No new dependency.

## Known limits

- Two patients can be given the same time.
- Patients under 21 can't be registered, so they can be booked but not marked as arrived.
- A visit recorded by another doctor doesn't close the appointment: move it to that doctor, or press Done.
- The name and mobile of someone who never came stay in the database.
