#!/usr/bin/env python3
"""The QR demo on one laptop: two clinics, two doctors and one patient, all made up.

  python3 demo.py up       starts CarePath, makes the people once, and prints the steps
  python3 demo.py down     stops it and deletes everything it made

The doctor is on the laptop, the patient on a phone on the same Wi-Fi. Needs Docker and Python 3, nothing else.
The first "up" builds CarePath and takes some minutes; later ones take about one. After a change of network, run
"up" again: the code on the screen has the laptop's address in it.

  --ip 192.168.1.20        the laptop's address, when the one it finds is wrong (a VPN, two networks)
  --port 8090              when 8080 is taken
  --no-build               with the images carepath-backend:demo and carepath-web:demo as they are
"""
import argparse
import json
import os
import re
import secrets
import socket
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
SERVER = os.path.join(HERE, "..", "server")
ENV = os.path.join(HERE, ".env")
PEOPLE = os.path.join(HERE, "people.json")
COMPOSE = [os.path.join(SERVER, "docker-compose.yml"), os.path.join(HERE, "docker-compose.demo.yml")]
sys.dont_write_bytecode = True
sys.path.insert(0, os.path.join(HERE, "..", "check"))
from journey import Api, Clinic, Wrong, national_id, patient_body, token_in  # noqa: E402

OPERATOR = "operator@demo.test"
PATIENT = {"email": "sara@demo.test", "password": "sara-2027"}
SECRETS = ["DB_OWNER_PASSWORD", "DB_PASSWORD", "REDIS_PASSWORD", "PLATFORM_ADMIN_PASSWORD", "MANAGEMENT_PASSWORD",
           "JWT_SECRET", "NATIONAL_ID_PEPPER", "RATE_LIMIT_KEY_SECRET"]


def compose(*arguments):
    """Under its own name and with its own settings: a terminal set up for a real server would win over the file."""
    used = set()
    for path in COMPOSE:
        with open(path, encoding="utf-8") as text:
            used.update(re.findall(r"\$\{(\w+)", text.read()))
    clean = {k: v for k, v in os.environ.items() if k not in used and not k.startswith("COMPOSE_")}
    command = ["docker", "compose", "-p", "carepath-demo", "--env-file", ENV, "-f", COMPOSE[0], "-f", COMPOSE[1]]
    return subprocess.run(command + list(arguments), env=clean).returncode


def check_machine():
    """What would stop it with a message that helps nobody."""
    with open(os.path.join(SERVER, "db-init", "01-app-role.sh"), "rb") as script:
        if b"\r\n" in script.read():
            sys.exit("Git changed the line endings of these files, and the database can't read them. Clone the repository again.")
    try:
        real = subprocess.run(["docker", "ps", "-aq", "--filter", "label=com.docker.compose.project=carepath"],
                              capture_output=True, text=True)
    except FileNotFoundError:
        sys.exit("Docker isn't installed here.")
    if real.returncode != 0:
        sys.exit("Docker doesn't answer. Is it running?")
    if real.stdout.strip():
        sys.exit("A real CarePath is set up on this machine, and both use the same Docker network. Run the demo on another one.")


def read_settings():
    if not os.path.exists(ENV):
        return {}
    with open(ENV, encoding="utf-8") as lines:
        return dict(line.rstrip("\n").split("=", 1) for line in lines if "=" in line and not line.startswith("#"))


def write_settings(address, port):
    """The passwords are made once: the database keeps the first ones."""
    settings = read_settings() or {name: secrets.token_hex(32) for name in SECRETS}
    settings.update(APP_BASE_URL="http://%s:%d" % (address, port), DEMO_PORT=str(port), PLATFORM_ADMIN_EMAIL=OPERATOR,
                    COMPOSE_PROFILES="")
    with open(ENV, "w", encoding="utf-8") as out:
        out.write("# Made by demo.py for made-up people.\n")
        out.writelines("%s=%s\n" % item for item in settings.items())
    os.chmod(ENV, 0o600)
    return settings


def own_address():
    """The address this laptop uses on its network. Nothing is sent."""
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
        try:
            probe.connect(("192.0.2.1", 9))
            return probe.getsockname()[0]
        except OSError:
            sys.exit("This laptop is on no network. Join the phone's Wi-Fi, or give the address with --ip.")


def make_people(api, operator_password):
    operator = api.post(200, "/platform/auth/login", None, {"email": OPERATOR, "password": operator_password})["token"]
    wrote = Clinic(api, operator, "عيادة الدلتا", lambda who: who + "@delta.demo.test")
    asks = Clinic(api, operator, "عيادة النيل", lambda who: who + "@nile.demo.test")
    karim = wrote.doctor(operator, "كريم وهبة", "باطنة")
    mona = asks.doctor(operator, "منى عادل", "قلب وأوعية دموية")
    identity, name = national_id(1985, False), "سارة إبراهيم"

    # What the first clinic wrote.
    file = api.post(201, "/patients", karim["token"], patient_body(identity, name))
    visits, allergies = "/patients/{patientId}/visits", "/patients/{patientId}/allergies"
    api.post(201, allergies, karim["token"], {"substance": "بنسلين", "reaction": "طفح جلدي وصعوبة في التنفس"},
             patientId=file["id"])
    pressure = api.post(201, visits, karim["token"], {
        "diagnosis": "ضغط مرتفع", "notes": "الضغط 160/100. صداع من أسبوع. بدأت أملوديبين 5 مجم مرة يومياً."},
        patientId=file["id"])
    api.post(201, "/visits/{id}/amend", karim["token"], {
        "diagnosis": "ضغط مرتفع، درجة تانية", "notes": "القياس التاني 165/105. أملوديبين 10 مجم مرة يومياً.",
        "amendment_reason": "قياس تاني بعد ربع ساعة"}, id=pressure["id"])
    knee = api.post(201, visits, karim["token"], {"diagnosis": "التواء في الركبة", "notes": "الركبة الشمال. راحة أسبوعين."},
                    patientId=file["id"])

    def portal_link(clinic, doctor, patient_id):
        api.post(200, "/patients/{id}/portal-access/card-check", clinic.admin["token"], {"national_id": identity}, id=patient_id)
        return token_in(api.post(200, "/patients/{id}/portal-access/setup-link", doctor["token"], id=patient_id)["setup_link"])

    api.post(200, "/portal/auth/setup", None, dict(PATIENT, token=portal_link(wrote, karim, file["id"])))
    portal = api.post(200, "/portal/auth/login", None, PATIENT)["token"]
    api.post(201, "/portal/visits/{id}/dispute", portal, {
        "reason": "ATTENDED_BUT_CONTENT_WRONG", "detail": "كانت الركبة اليمين"}, id=knee["id"])
    api.post(201, "/visits/{id}/dispute/responses", karim["token"], {"body": "راجعنا الأشعة، وهي فعلاً الركبة اليمين."},
             id=knee["id"])

    # The second clinic has only a file: its doctor knows nothing yet.
    here = api.post(201, "/patients", mona["token"], patient_body(identity, name))
    return {"clinic": asks.name, "email": mona["email"], "password": mona["password"], "file": here["id"]}


def steps(people, address, port):
    print("""
CarePath is ready. Everyone in it is made up.

LAPTOP, before you begin (Chrome, Edge or Firefox)
  1. Open        http://localhost:%(port)d/staff/login
  2. Clinic      %(clinic)s
     Email       %(email)s
     Password    %(password)s
  3. Open        http://localhost:%(port)d/staff/patients/%(file)d

PHONE, before you begin (same Wi-Fi)
  Open           %(base)s/portal/login
  If it doesn't open, the laptop's firewall is stopping it: allow port %(port)d, or "Docker", on private networks.

THE DEMO
  1. Laptop: "اطلب ملفه من العيادات التانية". The code shows.
  2. Phone: scan it with the camera, open the link, and sign in:
     Email       %(patient)s
     Password    %(secret)s
  3. Phone: who asks, which clinics, until when. Press "أوافق".
  4. Laptop: the record opens by itself. Nobody touches it.
  5. Phone: "شوف مين يقدر يشوف ملفك", then "وقّف".
  6. Laptop: within 15 seconds the record closes.

Again: press the button again. When you finish: python3 demo.py down
""" % dict(people, port=port, base="http://%s:%d" % (address, port), patient=PATIENT["email"], secret=PATIENT["password"]))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("step", choices=["up", "down"])
    parser.add_argument("--ip")
    parser.add_argument("--port", type=int, default=8080)
    parser.add_argument("--no-build", action="store_true")
    options = parser.parse_args()
    if options.step == "down":
        if not os.path.exists(ENV):
            sys.exit("There is no demo here.")
        if compose("down", "-v", "--remove-orphans") != 0:
            sys.exit("Not everything was removed. Is Docker running?")
        for made in (ENV, PEOPLE):
            if os.path.exists(made):
                os.remove(made)
        print("The demo and its people are gone.")
        return

    check_machine()
    address = options.ip or own_address()
    settings = write_settings(address, options.port)
    if compose("up", "-d", "--wait", "--no-build" if options.no_build else "--build") != 0:
        sys.exit("It didn't start: the lines above say why. If port %d is taken, add --port 8090." % options.port)
    if not os.path.exists(PEOPLE):
        people = make_people(Api("http://127.0.0.1:%d" % options.port), settings["PLATFORM_ADMIN_PASSWORD"])
        with open(PEOPLE, "w", encoding="utf-8") as out:
            json.dump(people, out, ensure_ascii=False)
    with open(PEOPLE, encoding="utf-8") as saved:
        steps(json.load(saved), address, options.port)


if __name__ == "__main__":
    # Windows' console isn't UTF-8 by itself.
    sys.stdout.reconfigure(encoding="utf-8")
    try:
        main()
    except Wrong as wrong:
        sys.exit("The people could not all be made: %s\nStart again: demo.py down, then demo.py up." % wrong)
