# Load test on the real server

The test in GitHub runs the server and the load generator on one shared cloud machine, so its numbers are only a guide.
The real answer comes from the hospital's own server, over the hospital's own network, before go-live.

## What the test does

`perf/load.js` plays a hospital shift. Every virtual user is one member of staff with their own account (`lt-nurse-17`,
`lt-doctor-4` ...), signed in for the whole shift, pausing 5 to 15 seconds between pages like a real person. Out of every
25 people, 11 are nurses, 5 doctors, 2 reception, 1 outpatient clerk, 2 pharmacy, 2 lab and 2 finance.

They do the real work, not just reading:

- Reception registers patients, admits them into free beds, takes payment, discharges, and puts cleaned beds back in use.
- Doctors open charts, write round notes, order labs, prescribe, acknowledge results and write discharge orders.
- Nurses give due doses, take vitals, write notes, record fluids and ask the pharmacy for medicines.
- Pharmacy dispenses the requests, lab receives samples, enters and approves results, finance reads the bills and takes deposits.

When two people reach for the same bed, request or result at once, one wins and the other is told someone already did it.
The report counts these separately: they are normal, not errors. Sessions run longer than the 15-minute access token, so
the silent token refresh is tested too.

After the test, `perf/integrity.sql` checks that nothing went wrong under the pressure: no bed or patient admitted twice,
every unit of stock explained, every dispensed medicine on the bill, no lab order charged twice, nobody discharged with money
owed, and every admission and payment in the audit log exactly once.

| Mode | What it answers | Length |
|---|---|---|
| `smoke` | Does everything work? Run it first. | 2 min |
| `day` | Is it fast on a normal busy day and in a surge with twice the staff? Pass or fail. | 21 min |
| `ceiling` | How many staff working at once before it slows down? Steps up 100, 200, 300, 400, 600, 800. | 25 min |
| `soak` | Does it stay fast and steady for hours? Watches the app's memory. | 1 h (`SOAK_MIN`) |

Pass marks for `day`: 95% of requests under 0.5 s and 99% under 1.5 s on a normal day, under 0.5% errors; in the surge,
95% under 1.5 s and under 1% errors; no session lost, and no request still "busy" after the app's three retries.
`ceiling` reports the highest step where 95% of pages opened within 2 seconds with under 1% errors or give-ups.

When more work arrives than the server can do, it works on a fixed number of requests at once and answers the rest
"busy" straight away; the app waits a second and tries again, like the test does. The report shows these as "Busy".

How many staff to test with: count the people logged in at the busiest hour, usually the morning shift. For a 200-bed
hospital that is about 100. Use `STAFF=` that number for `day` and `soak`.

## On the hospital server (before go-live)

Use a fresh test install on the real server: install as in [go-live.md](go-live.md) up to "Start", run the first-run
command, and stop there. Do not run this on a server with real patients; `prepare` refuses if it finds any.

1. In `.env` add `CP_LOGINS_PER_MINUTE=600` (every test user signs in from one laptop), then `docker compose up -d backend`.
2. `perf/hospital-test.sh prepare` asks for a password for the 1,000 test accounts, fills the database with a year of data
   (20,000 patients, 200 beds, 170 inpatients) and starts measuring CPU, memory and the database every 15 seconds.

## From a laptop on the hospital network

Use a laptop plugged into the same network as the ward computers, not the server itself (the load generator would take the
server's CPU). It needs no internet during the test.

1. Install k6: Windows `winget install k6 --source winget`, Mac `brew install k6`, Linux: see k6.io/docs.
2. Trust the hospital certificate as for any workstation, or let k6 skip the check (the script already does: HTTPS itself
   is tested by the deploy check).
3. Copy `perf/load.js` to the laptop, open a terminal in that folder and run, changing the address and password:

```
k6 run --no-usage-report -e BASE_URL=https://carepath.hospital.local -e CP_PASSWORD=<test password> -e OUT=. -e MODE=smoke load.js
k6 run --no-usage-report -e BASE_URL=https://carepath.hospital.local -e CP_PASSWORD=<test password> -e OUT=. -e MODE=day -e STAFF=100 load.js
k6 run --no-usage-report -e BASE_URL=https://carepath.hospital.local -e CP_PASSWORD=<test password> -e OUT=. -e MODE=ceiling load.js
```

Each run writes `report.md` (and `k6-summary.json`) in the folder: rename it before the next run. Running `day` and
`ceiling` one after the other on the same data is fine.

## Afterwards, on the server

1. `perf/hospital-test.sh finish` stops the measuring, runs the data checks and prints CPU, memory and database use.
   Keep `perf/resources.md`, `perf/integrity.txt` and the laptop's `report.md` files with the go-live papers.
2. Remove `CP_LOGINS_PER_MINUTE` from `.env`.
3. `perf/hospital-test.sh wipe` deletes the test database. Then install for real from [go-live.md](go-live.md).

## If it does not pass

- Slow with the app's CPU near 100% per core: give the server more CPU cores.
- Slow with the database busy and up to 20 queries at once: raise `CP_DB_POOL` (default 20) in `.env` to 30 and
  `CP_MAX_ACTIVE_REQUESTS` (default 24) to 34, restart, test again.
- Many "Busy" retries in the report: the server is full and is protecting itself, so people see a short wait instead of
  everything slowing down. A few during the shift change are fine; on a normal day it needs more CPU cores. The app log
  says "Server busy: turned away ..." at most once a minute when it happens.
- App memory "KEPT GROWING" in a soak: send the report and `docker compose logs backend` to WM Solutions.
- A data check fails: do not go live. Send `perf/integrity.txt` to WM Solutions: it is a bug to fix first.
