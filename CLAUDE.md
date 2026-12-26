# CarePath: working rules

## Review

- Every pull request gets a review by a **fresh reviewer agent** before it is marked ready.
  - It uses `requesting-code-review/code-reviewer.md` and the most capable model available.
  - It reviews the whole PR range, with the plan's Review Focus.
- Sort its findings by their effect on a clinic, a patient or the operator.
  - Fix Critical and Important findings test-first: a test that fails, then the fix, then
    the full suite.
  - List the minor ones.
- The PR's "Fresh review" section lists every finding and what was done with it.
- A self-review replaces it only when no subagent tool exists, and the PR then says so.
- The owner is the only person on the project, so GitHub cannot require an approval. The
  fresh review is the second pair of eyes. It is an AI agent, not a person.

## API contract

- `docs/api/contract.txt` lists every endpoint under `/api/`: its parameters, request and
  response bodies, enums, the error shape and the error codes.
- `ApiContractTest` fails when the code and the file disagree.
- When a change is intended, regenerate the file (never edit it by hand) and say why in the
  PR:

  ```
  mvn -q -Dtest=ApiContractTest -Dcontract.update=true test
  ```

## Conventions

- One branch per piece of work. Pull requests open as drafts.
- No national ID in any column, log, URL, response or `toString`. Only its fingerprint is
  stored.
- Another clinic's record answers 404, never 403.
- Every endpoint is named in `AuthorizationCoverageTest`. Anything not named is denied.
- A new endpoint also gets a row in `EndpointRules` (who may call it, written from the design, not from the code)
  and a call in `deploy/check/journey.py`.
- Request bodies are DTOs with `@Valid` and size limits. No entity is ever bound from JSON.
- Flyway migrations are never edited once merged. Add a new one.
- Every new table and sequence gets the conditional `carepath_app` grants (no DELETE).
  `AppRoleGrantsIT` fails without them.
- Screen copy is added in both `ar` and `en`, and checked right to left and left to right.
- CSP is `'self'` only: no inline script or style.

## Tests

- Backend:

  ```
  mvn -q verify
  ```

  Integration tests need Docker (Testcontainers).

- One integration test:

  ```
  mvn -q -B -Dit.test=X -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify
  ```

- Frontend:

  ```
  cd frontend && npm test && npm run typecheck && npm run build:live && npm run check:no-mock
  ```
