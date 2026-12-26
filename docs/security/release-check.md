# The release check: what it found

How to run it, and what each part does: [`deploy/check/README.md`](../../deploy/check/README.md).

## First run, 2026-12-26

On a fresh copy of the real setup, with made-up people. ZAP 2.17.1.

| Part | Result |
|---|---|
| The setup starts | Passed |
| The journey through the product | Passed. All 78 endpoints of the contract were called: 75 answered. The code by email and the reset by email only refused, because email is off in the check; `PasswordResetIT` and `EmailConfirmationIT` cover them |
| Backup, the disk deleted, restore | Passed. Everyone signed in with the same password and saw the same seven pages, also a patient looked up by national ID |
| The attack | Passed. 217,000 requests in five and a half minutes. No answer of 500, and every session still worked afterwards |

### What the attack reported

| Risk | Finding | What was done |
|---|---|---|
| High, low confidence | Path traversal, in the licence number of a new clinic | **Not a hole; accepted with its reason** (`zap-accepted.json`). The rule sends the word "facilities", then another one, and takes two different answers for a file that was read. The first was a new clinic with the licence number "facilities"; the second was refused |
| Low | A script typed in a diagnosis or a note comes back in the API's answer | Nothing. The answer is JSON, which a browser doesn't run. The pages show it as text, and their security policy allows no script of others |
| Low | "Timestamps" | Nothing. They are licence numbers |
| Low, seen in the log and not by ZAP | Text with a zero character (`\u0000`) is refused by the database, so the answer is 409 (conflict) where 400 (not valid) would be clearer | Nothing is saved, and nobody can type that character. Left as it is |

One of ZAP's 53 rules, Log4Shell, didn't run: it needs a server on the internet to call back to. CarePath doesn't use
Log4j's core, which is where that hole was.

### Shown to fail

- A changed diagnosis in what was remembered: "not the same as before: the visits".
- A web server without its security policy: five pages "NOT ACCEPTED".
- An attack stopped after a minute: "the attack was cut short".
- A live setup on the machine (`.env`, backups, or CarePath running): it doesn't start, and touches nothing.
