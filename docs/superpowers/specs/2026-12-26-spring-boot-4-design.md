# Spring Boot 4.2: design

The owner approved this design on 2026-12-26.

## Why

Free security fixes for Spring Boot 3.5 ended on 2026-06-30. Since then five libraries are updated by hand in
`pom.xml`, and six holes that only newer versions fix are accepted in `.trivyignore.yaml`. CarePath should be on a
version that still gets fixes before it holds real patients' records.

## Goals

- Run on Spring Boot 4.2, which gets free fixes until 2027-12-31.
- Remove the five versions set by hand, the Testcontainers one, and the six accepted holes that 4.2 closes.
- Nobody notices: the same screens, the same API, the same database.
- Every rule that the new version drops or changes without a build error is held by a test.

## Not goals

- New features of 4.2, tidying code that isn't touched, or new versions of other libraries.
- The token library: it stays at 0.12.6, with its accepted hole (it is in a feature CarePath doesn't use).
- Database, Redis, Java or frontend versions.

## Approaches

1. **4.2 with the new JSON library (Jackson 3), in one step.** Chosen. The trial showed that it works.
2. **4.2 with Spring's bridge to the old JSON library first.** Less to change now, but the bridge is already marked for
   removal, so the same files would be changed twice.
3. **4.1 or 4.0 first.** Smaller steps, but their free fixes end on 2027-07-31 and 2026-12-31.

Spring also has one switch that keeps most old JSON defaults. It isn't used: it writes times in UTC by another rule,
and it hides which rules CarePath depends on. Each rule that matters is set by name instead.

## What the trial showed (2026-12-26, a throwaway copy)

22 main files and 93 test files change, mostly imports. 1,327 integration tests and 604 unit tests pass, and
`docs/api/contract.txt` is the same. A scan of the package finds one known hole of 137 libraries, the token
library's. The Docker images and the release check weren't tried.

These change without a build error:

| What | What happens | Caught today? |
|---|---|---|
| The check that refuses to start without secrets | It is registered under a name 4.x doesn't read, so it never runs | **No.** All unit tests pass without it |
| A yes/no or number field left out of a request | Refused with 400; registering a patient breaks | Yes |
| The 20,000-character limit on text | Set in a new place, or lost | Yes |
| Unknown fields in a request | Accepted by default. CarePath sets its own rule, which still holds | Yes |
| The order of fields in an answer | Alphabetical | No |
| Enum values | Written and read by `toString()`, not by name. No enum has its own today | No |
| Text after the end of the JSON | Refused | No |

## Rules

- **BOOT-1.** The missing-secrets check runs when the real application starts. A test starts it and sees the refusal.
- **BOOT-2.** Answers keep the field order, enum names, dates and numbers they have now, and leave out nulls.
- **BOOT-3.** A request that leaves out a yes/no or number field is treated as now.
- **BOOT-4.** The JSON limits stay: 20,000 characters, decimals as numbers only, unknown fields refused.
- **BOOT-5.** Two things get stricter, both with 400 `MALFORMED_REQUEST`. CarePath's own screens send neither.
  - Text after the end of the JSON.
  - An address whose values Tomcat 11 can't read: a broken `%` code, letters that aren't valid UTF-8 (`%FF`), a
    value without a name (`?=1`), or more than 1,000 values. The version before dropped the first three silently and
    allowed 10,000 values. Found while building.
- **BOOT-6.** `docs/api/contract.txt` doesn't change, and no migration is added.
- **BOOT-7.** The version before still runs on the database after 4.2 has used it, so an update can be undone.
- **BOOT-8.** Every version is at least 14 days old on the day of the merge. 4.2.1 is from 2026-12-17, and
  ShedLock 7.13.0 from 2026-12-20, so the merge is on 2027-01-03 or later. ShedLock 7.12.0 is older but has a
  known hole.
- **BOOT-9.** `.trivyignore.yaml` keeps only the token library's entry, and the scan passes.

## Proof before the merge

The full suites, the release check with the attack scan, the going-back check of BOOT-7, and a fresh review.

## Left to the builder

How the files are split over commits, and the names of tests.
