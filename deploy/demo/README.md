# The QR demo on one laptop

Two clinics, two doctors and one patient, **all made up**. The doctor is on the laptop and the patient on a phone, on the
same Wi-Fi. It needs Docker and Python 3.

```bash
python3 deploy/demo/demo.py up
```

The first time builds CarePath and takes some minutes. It then prints the sign-ins and the steps, which take less than a
minute to show. On Windows write `py` instead of `python3`.

```bash
python3 deploy/demo/demo.py down
```

stops it and deletes everything it made. It has its own name, passwords and database (`carepath-demo`), and never touches
a real setup.

## When something is in the way

- **The phone doesn't open the page.** The laptop's firewall: allow port 8080, or Docker, on private networks. Some
  guest Wi-Fi keeps its devices apart: use the phone's own hotspot, with the laptop on it, and run `up` again.
- **Another network than before.** Run `up` again: the code has the laptop's address in it.
- **The address is wrong** (a VPN, or two networks): `up --ip 192.168.1.20`.
- **Port 8080 is taken:** `up --port 8090`.
- **The phone asks to sign in again after a reload.** Over plain http a phone doesn't keep the session. On a real server,
  over https, it does.

It is for showing, not for use: it runs over http, so never put a real person in it.
