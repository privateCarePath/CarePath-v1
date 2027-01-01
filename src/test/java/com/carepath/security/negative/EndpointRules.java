package com.carepath.security.negative;

import static com.carepath.domain.StaffType.ADMIN;
import static com.carepath.domain.StaffType.DOCTOR;
import static com.carepath.domain.StaffType.NURSE;
import static com.carepath.domain.StaffType.RECEPTIONIST;
import static com.carepath.security.negative.EndpointRules.Realm.OPERATOR;
import static com.carepath.security.negative.EndpointRules.Realm.PATIENT;
import static com.carepath.security.negative.EndpointRules.Realm.PUBLIC;
import static com.carepath.security.negative.EndpointRules.Realm.STAFF;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import com.carepath.domain.StaffType;
import com.carepath.support.PatientFixtures;

/**
 * Who may call each endpoint, a call that is valid, and whether it names a record of the clinic or the patient.
 * Written by hand from what each endpoint is for (the designs in {@code docs/superpowers/specs}). Never copy a
 * rule from the code to here: this table is what the code is checked against.
 */
final class EndpointRules {

    enum Realm { PUBLIC, STAFF, PATIENT, OPERATOR }

    /** @param namesARecord the call names something that belongs to one clinic, or to one patient */
    record Rule(String endpoint, Realm realm, Set<StaffType> roles, Function<ClinicWorld, Request> request,
                boolean namesARecord) {

        @Override
        public String toString() {
            return endpoint;
        }
    }

    /** Everyone who works in the clinic. */
    private static final Set<StaffType> ANY = EnumSet.allOf(StaffType.class);
    /** Who sees patients' files. An administrator who isn't also one of these doesn't (SEC-R5). */
    private static final Set<StaffType> CARE = EnumSet.of(DOCTOR, NURSE, RECEPTIONIST);
    private static final Set<StaffType> ADMINS = EnumSet.of(ADMIN);
    private static final Set<StaffType> DOCTORS = EnumSet.of(DOCTOR);

    private static final Map<String, Object> REASON = Map.of("reason", "Entered by mistake");

    private EndpointRules() {
    }

    static List<Rule> all() {
        List<Rule> rules = new ArrayList<>();

        // Steps someone takes before they can have a token, and the health probe.
        for (String open : List.of("GET /api/v1/health", "GET /api/v1/auth/options", "POST /api/v1/auth/login",
                "POST /api/v1/auth/refresh", "POST /api/v1/auth/logout", "POST /api/v1/auth/accept-invite",
                "POST /api/v1/auth/forgot-password", "POST /api/v1/auth/reset-password",
                "POST /api/v1/facilities/search", "POST /api/v1/platform/auth/login",
                "POST /api/v1/platform/auth/refresh", "POST /api/v1/platform/auth/logout",
                "POST /api/v1/portal/auth/setup", "POST /api/v1/portal/auth/link", "POST /api/v1/portal/auth/login",
                "POST /api/v1/portal/auth/refresh", "POST /api/v1/portal/auth/logout")) {
            rules.add(new Rule(open, PUBLIC, Set.of(), w -> Request.plain(), false));
        }

        // Everyone at work: their own account, the clinic's state, and a colleague's name.
        rules.add(own("POST /api/v1/auth/change-password", ANY, w -> Request.plain().with(
                Map.of("current_password", ClinicWorld.PASSWORD, "new_password", "another-password-2"))));
        rules.add(own("GET /api/v1/me/profile", ANY, w -> Request.plain()));
        rules.add(own("POST /api/v1/me/email-code", ANY, w -> Request.plain()));
        rules.add(own("POST /api/v1/me/email-code/confirm", ANY, w -> Request.plain().with(
                Map.of("code", ClinicWorld.EMAIL_CODE))));
        rules.add(own("GET /api/v1/clinic/status", ANY, w -> Request.plain()));
        rules.add(record("GET /api/v1/users/{id}", ANY, w -> Request.to(w.member(DOCTOR).userId())));

        // A doctor's own licence. Only one who isn't verified yet can send a number.
        rules.add(own("GET /api/v1/me/licence", DOCTORS, w -> Request.plain()));
        rules.add(own("PUT /api/v1/me/licence", DOCTORS, w -> Request.plain().by(w.waitingDoctor).with(
                Map.of("syndicate", "DOCTORS", "number", "3055" + w.clinic))));

        // The administrator runs the staff.
        rules.add(own("GET /api/v1/clinic/staff", ADMINS, w -> Request.plain()));
        rules.add(own("GET /api/v1/clinic/staff/pending", ADMINS, w -> Request.plain()));
        rules.add(own("GET /api/v1/clinic/staff/former", ADMINS, w -> Request.plain()));
        rules.add(own("POST /api/v1/users/invite", ADMINS, w -> Request.plain().with(Map.of("full_name", "Laila Samy",
                "email", "laila-" + UUID.randomUUID() + "@example.test", "staff_types", List.of("NURSE")))));
        rules.add(record("POST /api/v1/users/{id}/invite", ADMINS, w -> Request.to(w.invited.userId())));
        rules.add(record("POST /api/v1/clinic/staff/{roleId}/cancel", ADMINS, w -> Request.to(w.invited.grantId())));
        rules.add(record("POST /api/v1/clinic/staff/{roleId}/revoke", ADMINS,
                w -> Request.to(w.member(NURSE).grantId()).with(REASON)));
        rules.add(record("GET /api/v1/clinic/staff/people/{personId}", ADMINS,
                w -> Request.to(w.member(NURSE).personId())));
        rules.add(record("POST /api/v1/clinic/staff/people/{personId}/password-link", ADMINS,
                w -> Request.to(w.member(NURSE).personId())));
        rules.add(record("POST /api/v1/clinic/staff/people/{personId}/remove", ADMINS,
                w -> Request.to(w.member(NURSE).personId()).with(REASON)));
        rules.add(record("POST /api/v1/clinic/staff/people/{personId}/invite", ADMINS,
                w -> Request.to(w.former.personId()).with(Map.of("staff_types", List.of("NURSE")))));

        // The administrator answers for the clinic: patients' reports, and who opened a file.
        rules.add(own("GET /api/v1/clinic/disputes", ADMINS, w -> Request.plain()));
        rules.add(own("GET /api/v1/clinic/disputes/count", ADMINS, w -> Request.plain()));
        rules.add(record("GET /api/v1/clinic/access-log", ADMINS, w -> Request.plain().asking("file_no", w.fileNo)));

        // Patients' files.
        rules.add(own("POST /api/v1/patients", CARE, w -> Request.plain().with(person("Omar Nabil"))));
        rules.add(record("POST /api/v1/patients/lookup", CARE, w -> Request.plain().with(
                Map.of("national_id", w.nationalId))));
        rules.add(own("GET /api/v1/patients/search", CARE, w -> Request.plain().asking("q", "Mona Ali").asking("phone", "01001234567")));
        rules.add(record("GET /api/v1/patients/{id}", CARE, w -> Request.to(w.patient)));
        rules.add(record("PATCH /api/v1/patients/{id}", CARE, w -> Request.to(w.patient).with(
                Map.of("address", "12 Tahrir Street"))));

        // Files without an ID: a doctor or a nurse opens one, any of the three adds the ID, a doctor links (EMG).
        rules.add(own("POST /api/v1/patients/without-id", EnumSet.of(DOCTOR, NURSE), w -> Request.plain().with(
                Map.of("description", "Blue shirt"))));
        rules.add(own("GET /api/v1/patients/without-id", CARE, w -> Request.plain()));
        rules.add(record("POST /api/v1/patients/{id}/identity", CARE, w -> Request.to(w.waitingFile).with(
                person("Omar Nabil"))));
        rules.add(record("POST /api/v1/patients/{id}/link", DOCTORS, w -> Request.to(w.waitingFile).with(
                Map.of("main_patient_id", w.patient))));
        rules.add(record("POST /api/v1/patients/{id}/unlink", DOCTORS, w -> Request.to(w.linkedFile)));

        // Portal access: the desk checks the card, a doctor gives the link, an administrator takes access away.
        rules.add(record("GET /api/v1/patients/{id}/portal-access", CARE, w -> Request.to(w.patient)));
        rules.add(record("POST /api/v1/patients/{id}/portal-access/card-check", EnumSet.of(RECEPTIONIST, ADMIN),
                w -> Request.to(w.patient).with(Map.of("national_id", w.nationalId))));
        rules.add(record("POST /api/v1/patients/{id}/portal-access/setup-link", DOCTORS, w -> Request.to(w.patient)));
        rules.add(record("POST /api/v1/patients/{id}/portal-access/unlink", ADMINS,
                w -> Request.to(w.patient).with(REASON)));

        // Allergies: doctors and nurses read and add them, a doctor corrects or removes a line. The file that says "none known" must hold no allergy.
        rules.add(record("GET /api/v1/patients/{patientId}/allergies", EnumSet.of(DOCTOR, NURSE),
                w -> Request.to(w.patient)));
        rules.add(record("POST /api/v1/patients/{patientId}/allergies", EnumSet.of(DOCTOR, NURSE),
                w -> Request.to(w.patient).with(Map.of("substance", "Dust", "reaction", "Sneezing"))));
        rules.add(record("POST /api/v1/patients/{patientId}/allergies/none-known", EnumSet.of(DOCTOR, NURSE),
                w -> Request.to(w.waitingFile)));
        rules.add(record("POST /api/v1/allergies/{id}/correct", DOCTORS, w -> Request.to(w.allergy).with(
                Map.of("substance", "Amoxicillin", "reason", "Wrong word"))));
        rules.add(record("POST /api/v1/allergies/{id}/remove", DOCTORS, w -> Request.to(w.allergy).with(REASON)));

        // Sharing (SHR-1): only a doctor asks for a patient's record from other clinics, sees the answer and reads it.
        rules.add(record("POST /api/v1/patients/{patientId}/record-share/requests", DOCTORS, w -> Request.to(w.patient)));
        rules.add(record("GET /api/v1/patients/{patientId}/record-share", DOCTORS, w -> Request.to(w.patient)));
        rules.add(record("GET /api/v1/patients/{patientId}/record-share/record", DOCTORS, w -> Request.to(w.patient)));

        // Appointments: who sees patients runs the day; a doctor only their own list (APT-1).
        rules.add(own("GET /api/v1/appointments/doctors", CARE, w -> Request.plain()));
        rules.add(record("GET /api/v1/appointments", CARE, w -> Request.plain().asking("doctor_id",
                w.member(DOCTOR).userId())));
        rules.add(record("POST /api/v1/appointments", CARE, w -> Request.plain().with(Map.of("doctor_id",
                w.member(DOCTOR).userId(), "day", w.today.plusDays(1).toString(), "patient_id", w.patient))));
        rules.add(record("POST /api/v1/appointments/arrivals", CARE, w -> Request.plain().with(Map.of("doctor_id",
                w.member(DOCTOR).userId(), "patient_id", w.patient))));
        rules.add(record("POST /api/v1/appointments/call-next", CARE, w -> Request.plain().with(Map.of("doctor_id",
                w.member(DOCTOR).userId()))));
        rules.add(record("POST /api/v1/appointments/{id}/status", CARE, w -> Request.to(w.appointment).with(
                Map.of("version", 1, "to", "WAITING"))));
        rules.add(record("POST /api/v1/appointments/{id}/move", CARE, w -> Request.to(w.appointment).with(Map.of(
                "version", 1, "doctor_id", w.member(DOCTOR).userId(), "day", w.today.plusDays(2).toString()))));

        // Visits: only doctors write and read them; an administrator withdraws one, or a report of one.
        rules.add(record("POST /api/v1/patients/{patientId}/visits", DOCTORS, w -> Request.to(w.patient).with(
                Map.of("diagnosis", "Cough"))));
        rules.add(record("GET /api/v1/patients/{patientId}/visits", DOCTORS, w -> Request.to(w.patient)));
        rules.add(record("POST /api/v1/visits/{id}/amend", DOCTORS, w -> Request.to(w.visit).with(
                Map.of("diagnosis", "Cold", "amendment_reason", "Wrong word"))));
        rules.add(record("POST /api/v1/visits/{id}/void", ADMINS, w -> Request.to(w.visit).with(REASON)));
        rules.add(record("POST /api/v1/visits/{id}/dispute/responses", EnumSet.of(DOCTOR, ADMIN),
                w -> Request.to(w.disputedVisit).with(Map.of("body", "We are checking"))));
        rules.add(record("POST /api/v1/visits/{id}/dispute/withdraw", ADMINS,
                w -> Request.to(w.disputedVisit).with(REASON)));

        // The patient's own portal.
        rules.add(patient("GET /api/v1/portal/me", w -> Request.plain(), false));
        rules.add(patient("GET /api/v1/portal/visits", w -> Request.plain(), false));
        rules.add(patient("GET /api/v1/portal/history.pdf", w -> Request.plain().asking("lang", "EN"), false));
        rules.add(patient("GET /api/v1/portal/access-log", w -> Request.plain(), false));
        rules.add(patient("GET /api/v1/portal/allergies", w -> Request.plain(), false));
        rules.add(patient("GET /api/v1/portal/visits/{id}", w -> Request.to(w.visit), true));
        rules.add(patient("POST /api/v1/portal/visits/{id}/confirm", w -> Request.to(w.visit), true));
        rules.add(patient("POST /api/v1/portal/visits/{id}/dispute", w -> Request.to(w.visit).with(
                Map.of("reason", "I_DID_NOT_ATTEND")), true));
        // A code that isn't for this patient gets one quiet refusal, a 400 and not a 404 (RecordShareConsentIT).
        rules.add(patient("POST /api/v1/portal/record-shares/open", w -> Request.plain().with(
                Map.of("token", w.shareToken, "language", "AR")), false));
        rules.add(patient("POST /api/v1/portal/record-shares/agree", w -> Request.plain().with(
                Map.of("token", w.shareToken, "clinic_ids", List.of(w.otherClinicOfPatient),
                        "consent_version", "draft-2", "language", "AR")), false));
        rules.add(patient("POST /api/v1/portal/record-shares/refuse", w -> Request.plain().with(
                Map.of("token", w.shareToken)), false));
        rules.add(patient("GET /api/v1/portal/record-shares", w -> Request.plain(), false));
        rules.add(patient("POST /api/v1/portal/record-shares/{id}/stop", w -> Request.to(w.share), true));

        // The operator looks after every clinic, so no record is another clinic's to them.
        rules.add(operator("GET /api/v1/platform/facilities", w -> Request.plain()));
        rules.add(operator("POST /api/v1/platform/facilities", w -> Request.plain().with(Map.of("type", "CLINIC",
                "name", "New clinic", "phone", "0862345561", "license_number", "MOH-" + UUID.randomUUID(),
                "first_admin", Map.of("full_name", "Hala Samir",
                        "email", "hala-" + UUID.randomUUID() + "@example.test")))));
        rules.add(operator("GET /api/v1/platform/facilities/{id}", w -> Request.to(w.clinic)));
        rules.add(operator("POST /api/v1/platform/facilities/{id}/first-admin/invite",
                w -> Request.to(w.waitingClinic)));
        rules.add(operator("POST /api/v1/platform/facilities/{id}/verify", w -> Request.to(w.waitingClinic).with(
                Map.of("checks", List.of("LICENCE", "PHONE", "ADDRESS")))));
        rules.add(operator("POST /api/v1/platform/facilities/{id}/reject",
                w -> Request.to(w.waitingClinic).with(REASON)));
        rules.add(operator("POST /api/v1/platform/facilities/{id}/suspend", w -> Request.to(w.clinic).with(REASON)));
        rules.add(operator("GET /api/v1/platform/doctors", w -> Request.plain()));
        rules.add(operator("GET /api/v1/platform/doctors/{id}", w -> Request.to(w.waitingLicence)));
        rules.add(operator("POST /api/v1/platform/doctors/{id}/verify", w -> Request.to(w.waitingLicence).with(
                Map.of("checks", List.of("REGISTER", "CARD")))));
        rules.add(operator("POST /api/v1/platform/doctors/{id}/reject",
                w -> Request.to(w.waitingLicence).with(REASON)));
        rules.add(operator("POST /api/v1/platform/doctors/{id}/withdraw",
                w -> Request.to(w.verifiedLicence).with(REASON)));
        return List.copyOf(rules);
    }

    /** A call about the caller's own account, or the clinic as a whole: there is no other clinic's record to name. */
    private static Rule own(String endpoint, Set<StaffType> roles, Function<ClinicWorld, Request> request) {
        return new Rule(endpoint, STAFF, roles, request, false);
    }

    private static Rule record(String endpoint, Set<StaffType> roles, Function<ClinicWorld, Request> request) {
        return new Rule(endpoint, STAFF, roles, request, true);
    }

    private static Rule patient(String endpoint, Function<ClinicWorld, Request> request, boolean namesARecord) {
        return new Rule(endpoint, PATIENT, Set.of(), request, namesARecord);
    }

    private static Rule operator(String endpoint, Function<ClinicWorld, Request> request) {
        return new Rule(endpoint, OPERATOR, Set.of(), request, false);
    }

    /** Someone nobody has registered yet. */
    private static Map<String, Object> person(String name) {
        Map<String, Object> body = PatientFixtures.byNationalId(PatientFixtures.nationalId(1985), name, "01001234569");
        body.put("acknowledge_duplicate_warning", true);
        return body;
    }
}
