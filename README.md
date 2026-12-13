# CarePath

One product for clinics and hospitals. Every hospital and clinic runs its own CarePath box, so it keeps working
with no internet; a cloud hub in Egypt links the sites through one patient record and the patient app.

| Part | What it is | Runs | Read first |
|---|---|---|---|
| [`site/`](site/) | The box installed at each hospital and clinic: admissions and beds, doctors' orders, nursing, pharmacy, lab, theatre, billing, discharge | One server per hospital or clinic | [`site/README.md`](site/README.md), [`site/docs/go-live.md`](site/docs/go-live.md) |
| [`hub/`](hub/) | The cloud hub: patient identity, shared record and consent, patient app, site registry | One cloud server in Egypt | [`hub/README.md`](hub/README.md) |
| `contract/` | The FHIR messages site and hub exchange (comes in milestone C2) | Library used by both | — |

The plan, its decisions and milestones (C0 to C7) are in the "CarePath connected platform plan" doc.

## Checks

| Workflow | Runs when | What it proves |
|---|---|---|
| Hub CI | `hub/` changes | Backend tests, frontend tests and build, server images |
| Site CI | `site/` changes | Backend unit and integration tests, frontend tests and build |
| Site deploy check | `site/` changes | HTTPS, encrypted backup, restore into scratch and live databases, first-run setup |
| Site load and security test | push to `perf/...`, or by hand | A real hospital day under load, data checks, OWASP ZAP scan |
| Security scan | every push and every Monday | No secrets in the history, no critical known vulnerabilities in any part |

## History

`hub/` was this repo's `main` until December 2026; `site/` was the `hospital` branch. Both histories are kept:
`git log --follow site/backend/pom.xml` goes back to the first hospital commit.
