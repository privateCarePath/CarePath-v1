## What changes for people

## How it was tested

## Fresh review: findings and what was done

<!-- Every finding from the fresh reviewer agent: fixed (with its test), ruled on (with the reason), or a deferred minor. See CLAUDE.md. -->

## API contract changed?

<!-- If docs/api/contract.txt changed: what, and why the frontend still matches. Otherwise: No. -->

## Database migration?

<!-- If there is a new migration: does it only add things, so that the version before still runs on the new database, or does it change or remove something? Is it safe on a live database (locks, backfills, existing rows)? Does every new table and sequence have the carepath_app grants? Otherwise: No. -->

## Security

- [ ] New routes are named in `AuthorizationCoverageTest`
- [ ] Another clinic gets 404
- [ ] No national ID anywhere (column, log, URL, response, `toString`)
