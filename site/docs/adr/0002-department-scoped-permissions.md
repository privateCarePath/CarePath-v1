# ADR 0002: Department-scoped sessions and a per-hospital permission matrix

Status: accepted

## Context
The legacy system asks the user to pick a department at login, and staff often work in two
departments. Hospitals differ in who may do what (for example whether reception may discharge).

## Decision
Permissions belong to departments, not to individual users. A session is bound to one department; a
user with several departments chooses one and can switch (new tokens). The matrix
`department × screen × action` is stored per hospital and starts from a shared default. Checks run on
the server on every endpoint via `@perm.can(...)`.

## Consequences
Simple for hospital admins (8 departments, not hundreds of users), clear audit (every action has a
department), and the menu always matches what the server allows. Per-user exceptions are not
supported; add them later as an override table if a customer needs it.
