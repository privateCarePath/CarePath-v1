#!/usr/bin/env python3
"""Goes through CarePath by its API, with made-up people, and reads it back later.

  journey.py run    --base URL --contract FILE --out state.json [--proxy URL]
  journey.py verify --base URL --state state.json
  journey.py alive  --base URL --state state.json

run     lives a clinic's life: operator, clinics, staff, doctors' licences, patients with and without an ID,
        appointments, visits, a report, the portal. Every answer must be the expected one. It then prints the
        endpoints of the contract that it didn't call, and those that only refused (email is off here).
verify  signs in again with the same passwords and compares what each person sees with what they saw then.
alive   says whether each session of the run still works, so an attack made with them reached the product.

Only Python's own library. state.json holds passwords of made-up people: it is deleted with the check.
"""
import argparse
import http.client
import json
import random
import re
import string
import sys
import urllib.parse

API = "/api/v1"
VERIFY_CHECKS = ["LICENCE", "PHONE", "ADDRESS"]
DOCTOR_CHECKS = ["REGISTER", "CARD"]


class Wrong(Exception):
    pass


class Api:
    def __init__(self, base, proxy=None):
        self.base = base.rstrip("/")
        self.proxy = proxy
        self.answered = set()
        self.refused = set()

    def call(self, expected, method, template, who=None, body=None, query=None, cookie=None, **path):
        """Calls "/patients/{id}" with id=7, and gives (json or bytes, cookies)."""
        address = API + template
        for name, value in path.items():
            address = address.replace("{%s}" % name, urllib.parse.quote(str(value), safe=""))
        if "{" in address:
            raise Wrong("no value for " + address)
        if query:
            address += "?" + urllib.parse.urlencode(query)
        headers = {"Accept": "application/json, application/pdf"}
        if who:
            headers["Authorization"] = "Bearer " + who
        if cookie:
            headers["Cookie"] = cookie
        data = None
        if body is not None:
            data = json.dumps(body).encode()
            headers["Content-Type"] = "application/json"

        target = urllib.parse.urlsplit(self.proxy or self.base)
        connection = http.client.HTTPConnection(target.hostname, target.port or 80, timeout=60)
        try:
            connection.request(method, (self.base if self.proxy else "") + address, data, headers)
            answer = connection.getresponse()
            content = answer.read()
        finally:
            connection.close()
        endpoint = "%s %s%s" % (method, API, template)
        if answer.status != expected:
            raise Wrong("%s answered %d, not %d: %s" % (endpoint, answer.status, expected,
                                                        content[:400].decode("utf-8", "replace")))
        (self.answered if expected < 400 else self.refused).add(endpoint)
        cookies = "; ".join(c.split(";")[0] for c in answer.headers.get_all("Set-Cookie") or [])
        if "json" in (answer.headers.get("Content-Type") or ""):
            content = json.loads(content)
        return content, cookies

    def get(self, template, who=None, query=None, **path):
        return self.call(200, "GET", template, who, None, query, **path)[0]

    def post(self, expected, template, who=None, body=None, **path):
        return self.call(expected, "POST", template, who, body, **path)[0]


def digits(count):
    return "".join(random.choice(string.digits) for _ in range(count))


def email(who):
    return "%s-%s@example.test" % (who, "".join(random.choice(string.ascii_lowercase) for _ in range(12)))


def national_id(year, male):
    """The shape of an Egyptian national ID, with a random serial number: nobody's on purpose."""
    return "2%02d0115" % (year % 100) + "01" + digits(3) + str(random.choice([1, 3, 5, 7, 9] if male else [2, 4, 6, 8])) \
        + digits(1)


def token_in(link):
    return re.search(r"token=([A-Za-z0-9_-]+)", link).group(1)


class Clinic:
    def __init__(self, api, operator, name, address=email):
        """`address` gives each person's email, from their job."""
        self.api = api
        self.name = name
        self.address = address
        self.admin = {"email": address("admin"), "password": "Check-admin-pass-1"}
        opened = api.post(201, "/platform/facilities", operator, {
            "type": "CLINIC", "name": name, "phone": "0862" + digits(6), "address": "12 Corniche Street, Rosetta",
            "license_number": "MOH-" + digits(10),
            "first_admin": {"full_name": "Hoda Mansour", "email": self.admin["email"]}})
        self.id = opened["facility_id"]
        # The first link got lost, so the operator gives another.
        link = api.post(201, "/platform/facilities/{id}/first-admin/invite", operator, id=self.id)
        api.post(200, "/auth/accept-invite", None,
                 {"token": token_in(link["invite_url"]), "password": self.admin["password"]})
        api.post(200, "/platform/facilities/{id}/verify", operator, {"checks": VERIFY_CHECKS}, id=self.id)
        self.admin["token"] = self.sign_in(self.admin)

    def sign_in(self, person):
        return self.api.post(200, "/auth/login", None, {"facility_id": self.id, "email": person["email"],
                                                        "password": person["password"]})["token"]

    def invite(self, name, *types, specialty=None):
        person = {"email": self.address(types[0].lower()), "password": "Check-%s-pass-1" % types[0].lower()}
        body = {"full_name": name, "email": person["email"], "staff_types": list(types)}
        if specialty:
            body["specialty"] = specialty
        invited = self.api.post(201, "/users/invite", self.admin["token"], body)
        person.update(link=invited["invite_url"], user_id=invited["user_id"], role_id=invited["staff_role_id"])
        return person

    def hire(self, name, *types, specialty=None):
        person = self.invite(name, *types, specialty=specialty)
        self.api.post(200, "/auth/accept-invite", None,
                      {"token": token_in(person["link"]), "password": person["password"]})
        person["token"] = self.sign_in(person)
        roster = self.api.get("/clinic/staff", self.admin["token"])
        person["person_id"] = next(r["person_id"] for r in roster if r["user_id"] == person["user_id"])
        return person

    def doctor(self, operator, name, specialty="General practice"):
        """A doctor whose licence the operator has checked."""
        person = self.hire(name, "DOCTOR", specialty=specialty)
        self.send_licence(person)
        licence = self.waiting(operator, name)
        self.api.get("/platform/doctors/{id}", operator, id=licence)
        self.api.post(200, "/platform/doctors/{id}/verify", operator, {"checks": DOCTOR_CHECKS}, id=licence)
        return person

    def send_licence(self, doctor):
        self.api.call(200, "PUT", "/me/licence", doctor["token"], {"syndicate": "DOCTORS", "number": digits(7)})

    def waiting(self, operator, name):
        items = self.api.get("/platform/doctors", operator, {"status": "PENDING"})["items"]
        return next(i["id"] for i in items if name in json.dumps(i, ensure_ascii=False))


def patient_body(identity, name):
    return {"identifier_type": "NATIONAL_ID", "national_id": identity, "full_name": name, "phone": "011" + digits(8)}


def session(api, realm, body):
    """Signs in, gets a new token with the cookie, and signs out: a session of its own, so the others live on."""
    signed_in, cookie = api.call(200, "POST", realm + "/login", None, body)
    refreshed, cookie = api.call(200, "POST", realm + "/refresh", None, cookie=cookie)
    api.call(200, "POST", realm + "/logout", None, cookie=cookie)
    return signed_in["token"]


def run(api, operator_email, operator_password):
    api.get("/health")
    api.get("/auth/options")
    operator_login = {"email": operator_email, "password": operator_password}
    session(api, "/platform/auth", operator_login)
    operator = api.post(200, "/platform/auth/login", None, operator_login)["token"]

    # --- Clinics: two that work, one refused, one suspended.
    clinic = Clinic(api, operator, "Check clinic " + digits(6))
    other = Clinic(api, operator, "Other check clinic " + digits(6))
    refused = api.post(201, "/platform/facilities", operator, {
        "type": "CLINIC", "name": "Refused check clinic", "phone": "0862" + digits(6), "license_number": "MOH-" + digits(10),
        "first_admin": {"full_name": "Sami Adel", "email": email("refused")}})["facility_id"]
    api.post(200, "/platform/facilities/{id}/reject", operator, {"reason": "No such licence"}, id=refused)
    suspended = Clinic(api, operator, "Suspended check clinic " + digits(6))
    api.post(200, "/platform/facilities/{id}/suspend", operator, {"reason": "Closed for repairs"}, id=suspended.id)
    api.get("/platform/facilities", operator)
    api.get("/platform/facilities/{id}", operator, id=clinic.id)
    api.post(200, "/facilities/search", None, {"name": "Check clinic"})

    # --- Staff: joining, leaving, coming back, passwords.
    admin = clinic.admin["token"]
    doctor = clinic.doctor(operator, "Karim Wahba")
    desk = clinic.hire("شيماء البحيري", "RECEPTIONIST")
    nurse = clinic.hire("Nadia Helmy", "NURSE")
    late = clinic.invite("Laila Samy", "NURSE")
    api.post(201, "/users/{id}/invite", admin, id=late["user_id"])
    api.get("/clinic/staff/pending", admin)
    api.post(204, "/clinic/staff/{roleId}/cancel", admin, roleId=late["role_id"])
    leaver = clinic.hire("Omar Nabil", "NURSE")
    api.post(204, "/clinic/staff/{roleId}/revoke", admin, {"reason": "Moved to another clinic"}, roleId=leaver["role_id"])
    away = clinic.hire("Dina Fathy", "RECEPTIONIST")
    api.post(204, "/clinic/staff/people/{personId}/remove", admin, {"reason": "On leave"}, personId=away["person_id"])
    api.get("/clinic/staff/former", admin)
    api.post(201, "/clinic/staff/people/{personId}/invite", admin, {"staff_types": ["RECEPTIONIST"]},
             personId=away["person_id"])
    api.get("/clinic/staff/people/{personId}", admin, personId=doctor["person_id"])
    session(api, "/auth", {"facility_id": clinic.id, "email": nurse["email"], "password": nurse["password"]})
    api.post(200, "/auth/change-password", nurse["token"],
             {"current_password": nurse["password"], "new_password": "Check-nurse-pass-2"})
    link = api.post(201, "/clinic/staff/people/{personId}/password-link", admin, personId=nurse["person_id"])
    nurse["password"] = "Check-nurse-pass-3"
    api.post(200, "/auth/accept-invite", None, {"token": token_in(link["invite_url"]), "password": nurse["password"]})
    nurse["token"] = clinic.sign_in(nurse)
    for page in ("/me/profile", "/clinic/status"):
        api.get(page, nurse["token"])
    api.get("/users/{id}", nurse["token"], id=doctor["user_id"])
    # Email is off in the check, so these refuse, or do nothing. The integration tests cover them.
    api.post(503, "/me/email-code", nurse["token"])
    api.post(400, "/me/email-code/confirm", nurse["token"], {"code": "123456"})
    api.post(202, "/auth/forgot-password", None, {"facility_id": clinic.id, "email": nurse["email"]})
    api.post(400, "/auth/reset-password", None, {"token": "x" * 43, "password": "Check-nurse-pass-4"})

    # --- Doctors whose licence is refused, or withdrawn later.
    newcomer = clinic.hire("Tarek Hosny", "DOCTOR", specialty="Dentistry")
    clinic.send_licence(newcomer)
    licence = clinic.waiting(operator, "Tarek Hosny")
    api.post(200, "/platform/doctors/{id}/reject", operator, {"reason": "The number is someone else's"}, id=licence)
    api.get("/me/licence", newcomer["token"])
    clinic.send_licence(newcomer)
    licence = clinic.waiting(operator, "Tarek Hosny")
    api.post(200, "/platform/doctors/{id}/verify", operator, {"checks": DOCTOR_CHECKS}, id=licence)
    api.post(200, "/platform/doctors/{id}/withdraw", operator, {"reason": "Struck off the register"}, id=licence)

    # --- Patients.
    identity = national_id(1978, False)
    name = "سعاد الششتاوي"
    registration = patient_body(identity, name)
    patient = api.post(201, "/patients", desk["token"], registration)
    api.post(200, "/patients/lookup", desk["token"], {"national_id": identity})
    api.get("/patients/search", desk["token"], {"q": name, "phone": registration["phone"]})
    api.call(200, "PATCH", "/patients/{id}", desk["token"], {
        "address": "9 Corniche Street, Rosetta", "blood_type": "O+", "emergency_contact_name": "Wagdy Elshishtawy",
        "emergency_contact_phone": "012" + digits(8)}, id=patient["id"])
    waiting = [api.post(201, "/patients/without-id", nurse["token"], {
        "description": "Man, about %d, blue shirt" % age, "acknowledge_duplicate_warning": True}) for age in (30, 50, 70)]
    api.get("/patients/without-id", desk["token"])
    api.post(200, "/patients/{id}/identity", desk["token"], patient_body(national_id(1981, True), "Ramy Elgohary"),
             id=waiting[0]["id"])
    api.post(200, "/patients/{id}/link", doctor["token"], {"main_patient_id": patient["id"]}, id=waiting[1]["id"])
    api.post(200, "/patients/{id}/unlink", doctor["token"], id=waiting[1]["id"])
    api.post(200, "/patients/{id}/link", doctor["token"], {"main_patient_id": patient["id"]}, id=waiting[2]["id"])
    api.get("/patients/{id}", desk["token"], id=patient["id"])

    # --- The day's list: one booked, one by phone who is moved and then cancelled, one who walks in without a booking.
    listed = api.get("/appointments/doctors", desk["token"])
    if doctor["user_id"] not in [d["id"] for d in listed]:
        raise Wrong("the doctor can't be booked")
    whose = {"doctor_id": doctor["user_id"]}
    today = api.get("/appointments", desk["token"], whose)["today"]
    booked = api.post(201, "/appointments", desk["token"], {
        "doctor_id": doctor["user_id"], "day": today, "time": "18:30", "patient_id": patient["id"], "note": "معاها الأشعة"})
    caller = api.post(201, "/appointments", nurse["token"], {
        "doctor_id": doctor["user_id"], "day": today, "full_name": "Ragy Elbadry", "phone": "011" + digits(8)})
    caller = api.post(200, "/appointments/{id}/move", desk["token"], {
        "version": caller["version"], "doctor_id": doctor["user_id"], "day": today, "time": "19:00"}, id=caller["id"])
    api.post(200, "/appointments/{id}/status", desk["token"], {
        "version": caller["version"], "to": "CANCELLED"}, id=caller["id"])
    walk_in = api.post(200, "/appointments/arrivals", desk["token"], {
        "doctor_id": doctor["user_id"], "patient_id": waiting[0]["id"]})
    if walk_in["number"] != 3:
        raise Wrong("the walk-in got the wrong number: %s" % walk_in)
    booked = api.post(200, "/appointments/{id}/status", desk["token"], {
        "version": booked["version"], "to": "WAITING"}, id=booked["id"])

    # --- Both wait. The lower number goes in first, nobody else goes in meanwhile, and a visit ends each turn.
    visits = "/patients/{patientId}/visits"
    first = None
    for turn, caller_in, diagnosis in ((booked, nurse, "Hypertension"), (walk_in, doctor, "Common cold")):
        if api.get("/appointments", doctor["token"], whose).get("next") != turn["id"]:
            raise Wrong("the page names the wrong next patient, not %s" % turn)
        called = api.post(200, "/appointments/call-next", caller_in["token"], whose)
        if (called["id"], called["status"]) != (turn["id"], "WITH_DOCTOR"):
            raise Wrong("the wrong patient was called: %s, not %s" % (called, turn))
        if turn is booked:
            api.post(409, "/appointments/call-next", desk["token"], whose)
        visit = api.post(201, visits, doctor["token"], {"diagnosis": diagnosis, "notes": "صداع من أسبوع. BP 160/100"},
                         patientId=turn["patient_id"])
        first = first or visit
    # A third is called, and leaves before the visit is done.
    leaves = api.post(200, "/appointments/arrivals", nurse["token"], {
        "doctor_id": doctor["user_id"], "patient_id": waiting[1]["id"]})
    leaves = api.post(200, "/appointments/call-next", doctor["token"], whose)
    api.post(200, "/appointments/{id}/status", desk["token"], {
        "version": leaves["version"], "to": "CANCELLED"}, id=leaves["id"])
    for reader in (doctor, desk):
        day = api.get("/appointments", reader["token"], whose)
        lines = day["appointments"]
        if [a["status"] for a in lines] != ["DONE", "CANCELLED", "DONE", "CANCELLED"] or "next" in day:
            raise Wrong("the visits didn't close the day: %s" % day)
        if [a.get("without_visit") for a in lines] != ([False, None, False, None] if reader is doctor else [None] * 4):
            raise Wrong("wrong about who had a visit, or told the wrong person: %s" % lines)
        if ["arrived_at" in a for a in lines] != [True, False, True, True]:
            raise Wrong("wrong about who came: %s" % lines)

    # --- Visits.
    api.post(201, "/visits/{id}/amend", doctor["token"], {
        "diagnosis": "Stage 2 hypertension", "amendment_reason": "Second reading"}, id=first["id"])
    second = api.post(201, visits, doctor["token"], {"diagnosis": "Sprained knee", "notes": "Left knee"},
                      patientId=patient["id"])
    mistake = api.post(201, visits, doctor["token"], {"diagnosis": "Asthma"}, patientId=patient["id"])
    api.post(200, "/visits/{id}/void", admin, {"reason": "Written in the wrong file"}, id=mistake["id"])
    third = api.post(201, visits, doctor["token"], {"diagnosis": "Common cold"}, patientId=patient["id"])

    # --- Allergies.
    allergies = "/patients/{patientId}/allergies"
    api.post(201, allergies, nurse["token"], {"substance": "فول سوداني", "reaction": "طفح جلدي"}, patientId=patient["id"])
    typo = api.post(201, allergies, doctor["token"], {"substance": "Penicilin"}, patientId=patient["id"])
    api.post(201, "/allergies/{id}/correct", doctor["token"], {
        "substance": "Penicillin", "reaction": "صعوبة في التنفس", "reason": "Spelling"}, id=typo["allergies"][-1]["id"])
    dust = api.post(201, allergies, nurse["token"], {"substance": "Dust"}, patientId=patient["id"])
    api.post(200, "/allergies/{id}/remove", doctor["token"], {"reason": "Tested: none"}, id=dust["allergies"][-1]["id"])

    # --- The portal, and the same person's file at the other clinic.
    portal = {"email": email("patient"), "password": "Check-patient-pass-1"}
    api.post(200, "/patients/{id}/portal-access/card-check", desk["token"], {"national_id": identity}, id=patient["id"])
    link = api.post(200, "/patients/{id}/portal-access/setup-link", doctor["token"], id=patient["id"])
    api.post(200, "/portal/auth/setup", None, dict(portal, token=token_in(link["setup_link"])))
    api.get("/patients/{id}/portal-access", desk["token"], id=patient["id"])
    other_doctor = other.doctor(operator, "Mona Refaat")
    theirs = api.post(201, "/patients", other_doctor["token"], patient_body(identity, name))
    api.post(201, visits, other_doctor["token"], {"diagnosis": "Migraine"}, patientId=theirs["id"])
    api.post(200, allergies + "/none-known", other_doctor["token"], patientId=theirs["id"])
    api.post(200, "/patients/{id}/portal-access/card-check", other.admin["token"], {"national_id": identity},
             id=theirs["id"])
    link = api.post(200, "/patients/{id}/portal-access/setup-link", other_doctor["token"], id=theirs["id"])
    api.post(200, "/portal/auth/link", None, dict(portal, token=token_in(link["setup_link"])))
    session(api, "/portal/auth", portal)
    portal["token"] = api.post(200, "/portal/auth/login", None, portal)["token"]
    api.get("/portal/me", portal["token"])
    api.get("/portal/visits/{id}", portal["token"], id=first["id"])
    api.get("/portal/access-log", portal["token"])
    answers = sorted(clinic["state"] for clinic in api.get("/portal/allergies", portal["token"]))
    if answers != ["LISTED", "NONE_KNOWN"]:
        raise Wrong("the allergies, to the patient: %s" % answers)
    for language in ("AR", "EN"):
        if not api.get("/portal/history.pdf", portal["token"], {"lang": language}).startswith(b"%PDF"):
            raise Wrong("the history isn't a PDF")
    api.post(201, "/portal/visits/{id}/confirm", portal["token"], id=third["id"])
    api.post(201, "/portal/visits/{id}/dispute", portal["token"], {
        "reason": "ATTENDED_BUT_CONTENT_WRONG", "detail": "كانت ركبتي اليمين"}, id=second["id"])
    api.get("/clinic/disputes/count", admin)
    api.post(201, "/visits/{id}/dispute/responses", doctor["token"], {"body": "We will look at the X-ray"}, id=second["id"])
    fourth = api.post(201, visits, doctor["token"], {"diagnosis": "Follow-up"}, patientId=patient["id"])
    api.post(201, "/portal/visits/{id}/dispute", portal["token"], {"reason": "ATTENDED_BUT_CONTENT_WRONG",
                                                                   "detail": "Not me"}, id=fourth["id"])
    api.post(204, "/visits/{id}/dispute/withdraw", admin, {"reason": "The patient called: a mistake"}, id=fourth["id"])
    api.get("/clinic/access-log", admin, {"file_no": patient["file_no"]})

    # --- The other clinic's doctor reads what this clinic wrote, with the patient's yes, until the patient stops it.
    share = "/patients/{patientId}/record-share"
    shares = "/portal/record-shares"
    at_other = dict(who=other_doctor["token"], patientId=theirs["id"])

    def ask():
        """A new code, as the phone reads it from the doctor's screen."""
        return {"token": token_in(api.post(201, share + "/requests", **at_other)["share_link"]), "language": "AR"}

    def doctor_sees(state):
        seen_now = api.get(share, **at_other)["state"]
        if seen_now != state:
            raise Wrong("the doctor sees %s, not %s" % (seen_now, state))
        api.call(200 if state == "OPEN" else 404, "GET", share + "/record", **at_other)

    def answer(code):
        offer = api.post(200, shares + "/open", portal["token"], code)
        if [c["id"] for c in offer["clinics"]] != [clinic.id] or "Mona Refaat" not in offer["consent"]["text"]:
            raise Wrong("what the patient is asked: %s" % offer)
        return dict(code, clinic_ids=[clinic.id], consent_version=offer["consent"]["version"])

    def listed(*expected):
        """Each as (open, why it ended, how often it was opened), in the order of the patient's page."""
        mine = [(s["open"], s.get("ended"), s["openings"]["total"]) for s in api.get(shares, portal["token"])]
        if mine != list(expected):
            raise Wrong("who can see my record: %s, not %s" % (mine, list(expected)))

    doctor_sees("NONE")
    # A no: the doctor isn't told, and the code doesn't work again.
    code = ask()
    doctor_sees("WAITING")
    api.post(204, shares + "/refuse", portal["token"], {"token": code["token"]})
    doctor_sees("WAITING")
    api.post(400, shares + "/open", portal["token"], code)
    # A new code ends the one before it.
    replaced, code = ask(), ask()
    api.post(400, shares + "/open", portal["token"], replaced)
    # A yes names its clinics, and works once.
    yes = answer(code)
    api.post(400, shares + "/agree", portal["token"], dict(yes, clinic_ids=[]))
    listed()
    agreed = api.post(201, shares + "/agree", portal["token"], yes)
    api.post(400, shares + "/agree", portal["token"], yes)
    doctor_sees("OPEN")
    record = api.get(share + "/record", **at_other)
    if [c["clinic"] for c in record["clinics"]] != [clinic.name]:
        raise Wrong("the shared record's clinics: %s" % [c["clinic"] for c in record["clinics"]])
    record = json.dumps(record, ensure_ascii=False)
    for needle, there in (("Stage 2 hypertension", True), ("صعوبة في التنفس", True), ("كانت ركبتي اليمين", True),
                          ("We will look at the X-ray", True), ("Asthma", False), ("Dust", False), ("Migraine", False),
                          (identity, False)):
        if (needle in record) != there:
            raise Wrong("the shared record %s \"%s\"" % ("doesn't have" if there else "has", needle))
    # Only that doctor: not their clinic's other people, and not the clinic that wrote it.
    api.call(403, "GET", share + "/record", other.admin["token"], patientId=theirs["id"])
    api.call(404, "GET", share + "/record", doctor["token"], patientId=patient["id"])
    log = json.dumps(api.get("/clinic/access-log", admin, {"file_no": patient["file_no"]}), ensure_ascii=False)
    if "Mona Refaat" in log or other.name in log:
        raise Wrong("the clinic that wrote the record was told who read it")
    listed((True, None, 2))
    # Asked again while the first is open: nothing changes until the patient agrees.
    code = ask()
    if api.get(share, **at_other).get("new_code_waiting") is not True:
        raise Wrong("the doctor isn't told that the new code waits")
    doctor_sees("OPEN")
    listed((True, None, 3))
    # The second yes takes the place of the first, and the phone says so.
    now = api.post(200, shares + "/open", portal["token"], code).get("shared_now")
    if not now or len(now["clinics"]) != 1:
        raise Wrong("the patient isn't told what they already share with this doctor")
    second_share = api.post(201, shares + "/agree", portal["token"], answer(code))
    if "new_code_waiting" in api.get(share, **at_other):
        raise Wrong("a used code still waits")
    listed((True, None, 0), (False, "REPLACED", 3))
    doctor_sees("OPEN")
    for share_id in (second_share["id"], second_share["id"], agreed["id"]):
        api.post(204, shares + "/{id}/stop", portal["token"], id=share_id)
    doctor_sees("NONE")
    listed((False, "STOPPED", 1), (False, "REPLACED", 3))

    # Someone whose access the other clinic takes away.
    api.post(200, "/patients/{id}/portal-access/unlink", other.admin["token"], {"reason": "Asked for it"}, id=theirs["id"])
    # The patient still sees who opened their record there.
    listed((False, "STOPPED", 1), (False, "REPLACED", 3))

    state = {
        "operator": operator_login, "clinic": clinic.id, "patient": patient["id"], "national_id": identity,
        "day": today, "people": {"admin": clinic.admin, "doctor": doctor, "desk": desk, "nurse": nurse},
        "portal": portal, "operator_token": operator}
    state["seen"] = seen(api, state, {name: p["token"] for name, p in state["people"].items()}, portal["token"], operator)
    return state


def seen(api, state, staff, portal, operator):
    """What each person sees: the same after the database was deleted and restored."""
    page = {
        "the clinic, to the operator": api.get("/platform/facilities/{id}", operator, id=state["clinic"]),
        "the staff": api.get("/clinic/staff", staff["admin"]),
        "the reports": api.get("/clinic/disputes", staff["admin"], {"unanswered": "false"}),
        "the patient's file": api.get("/patients/{id}", staff["desk"], id=state["patient"]),
        # By the fingerprint of the number, so the pepper is still the right one.
        "the patient, by national ID": api.post(200, "/patients/lookup", staff["nurse"],
                                                {"national_id": state["national_id"]}),
        # Not the answer's own "today", which moves on.
        "the day's appointments": api.get("/appointments", staff["desk"], {
            "doctor_id": state["people"]["doctor"]["user_id"], "day": state["day"]})["appointments"],
        "the visits": api.get("/patients/{patientId}/visits", staff["doctor"], patientId=state["patient"]),
        "the visits, to the patient": api.get("/portal/visits", portal),
        "the allergies": api.get("/patients/{patientId}/allergies", staff["nurse"], patientId=state["patient"]),
        "the allergies, to the patient": api.get("/portal/allergies", portal),
    }
    for what, needle in (("the day's appointments", "معاها الأشعة"), ("the visits", "صداع من أسبوع"), ("the reports", "كانت ركبتي اليمين"),
                         ("the visits, to the patient", "Stage 2 hypertension"),
                         ("the allergies", "فول سوداني"), ("the allergies, to the patient", "صعوبة في التنفس")):
        if needle not in json.dumps(page[what], ensure_ascii=False):
            raise Wrong("%s: \"%s\" isn't there" % (what, needle))
    return page


def verify(api, state):
    staff = {name: api.post(200, "/auth/login", None, {
        "facility_id": state["clinic"], "email": p["email"], "password": p["password"]})["token"]
        for name, p in state["people"].items()}
    portal = api.post(200, "/portal/auth/login", None, {k: state["portal"][k] for k in ("email", "password")})["token"]
    operator = api.post(200, "/platform/auth/login", None, state["operator"])["token"]
    now = seen(api, state, staff, portal, operator)
    changed = [what for what, then in state["seen"].items() if now[what] != then]
    if changed:
        raise Wrong("not the same as before: " + ", ".join(changed))
    return len(now)


def alive(api, state):
    for name, person in state["people"].items():
        try:
            api.get("/me/profile", person["token"])
        except Wrong as wrong:
            raise Wrong("the session of the %s ended: %s" % (name, wrong))
    api.get("/patients/{patientId}/visits", state["people"]["doctor"]["token"], patientId=state["patient"])
    api.get("/portal/me", state["portal"]["token"])
    api.get("/platform/facilities", state["operator_token"])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("step", choices=["run", "verify", "alive"])
    parser.add_argument("--base", required=True)
    parser.add_argument("--contract")
    parser.add_argument("--out")
    parser.add_argument("--state")
    parser.add_argument("--proxy")
    parser.add_argument("--operator-email")
    options = parser.parse_args()
    api = Api(options.base, options.proxy)
    if options.step == "run":
        # The password comes on standard input, so it isn't in the list of processes.
        state = run(api, options.operator_email, sys.stdin.readline().strip())
        with open(options.out, "w", encoding="utf-8") as out:
            json.dump(state, out, ensure_ascii=False)
        with open(options.contract, encoding="utf-8") as contract:
            listed = set(re.findall(r"^((?:GET|POST|PUT|PATCH|DELETE) /\S+)$", contract.read(), re.M))
        print("Journey: %d of %d endpoints answered." % (len(api.answered & listed), len(listed)))
        for title, some in (("Only refused, because email is off here", api.refused - api.answered),
                            ("Not called", listed - api.answered - api.refused),
                            ("Called, but not in the contract", api.answered - listed)):
            for endpoint in sorted(some):
                print("  %s: %s" % (title, endpoint))
    else:
        with open(options.state, encoding="utf-8") as saved:
            state = json.load(saved)
        if options.step == "verify":
            print("Read back: %d pages, each the same as before." % verify(api, state))
        else:
            alive(api, state)
            print("Every session of the journey still works.")


if __name__ == "__main__":
    try:
        main()
    except Wrong as wrong:
        print("FAILED: %s" % wrong, file=sys.stderr)
        sys.exit(1)
