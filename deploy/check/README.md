# The release check

Tries the whole product on a fresh copy of the real setup (`deploy/server`), with made-up people:

1. **The journey.** Everything starts, and `journey.py` goes through the product by its API: clinics, staff, doctors'
   licences, patients with and without an ID, appointments, visits, allergies, a report, the portal, a record
   shared by QR between two clinics. It prints any endpoint of
   `docs/api/contract.txt` that it didn't call.
2. **The backup.** Backed up, the database's disk deleted, restored with `restore.sh`. Then everyone signs in with
   the same password and must see exactly the same.
3. **The attack.** The journey goes through [ZAP](https://www.zaproxy.org), a free attack tool, which then attacks
   the pages and every request it saw, with that person signed in. The few it leaves out are printed, with the
   reason in `zap.yaml`.

## Before each release

On GitHub: **Actions, Release check, Run workflow.** Wait for green, then release. It costs nothing on a public
repository. Parts 1 and 2 also run by themselves on a pull request that changes `deploy/` or a migration.

On your own machine (docker, gpg, openssl, curl and python3):

```bash
./release-check.sh
```

`--no-attack` leaves out part 3. It never runs next to a live setup: it stops if `deploy/server` has an `.env` or
backups, or if CarePath is on the machine.

## When it is red

The last lines say which part failed, and above them is why.

- **The journey** or **the backup:** something people do every day is broken. Don't release.
- **The attack:** `NOT ACCEPTED` names the rule, the address and what was sent. The full report is in
  `deploy/check/report/zap-report.html`, or on GitHub under the run's "Artifacts". Fix the hole, with a test. If it
  can't harm CarePath, add it to `zap-accepted.json` with the reason. An answer of 500 also fails the check.
- **A new endpoint** is printed under "Not called": add it to `journey.py`, or the attack never sees it.

## A check that was cut off

If the machine went off in the middle, `deploy/server/.env` is left behind. Its first line says that it was made for
a check. Remove what is left:

```bash
docker compose -p carepath-check down -v --remove-orphans
```

```bash
head -n 1 ../server/.env | grep -q "release-check.sh" && rm -rf ../server/.env ../server/backups
```
