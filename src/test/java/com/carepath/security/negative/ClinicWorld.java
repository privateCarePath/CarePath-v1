package com.carepath.security.negative;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.carepath.appointment.ClinicDay;
import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.JwtService;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.AllergyFixtures;
import com.carepath.support.AppointmentFixtures;
import com.carepath.support.PatientFixtures;
import com.carepath.support.PlatformFixtures;
import com.carepath.support.PortalFixtures;
import com.carepath.support.ShareFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.VisitFixtures;
import tools.jackson.databind.ObjectMapper;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** One verified clinic with one of everything an endpoint can name, and a real token for everyone in it. */
final class ClinicWorld {

    static final String PASSWORD = "world-password-1";
    static final String EMAIL_CODE = "123456";

    /** What a world is built with. The two hashes are made once: BCrypt is slow on purpose. */
    record Tools(MockMvc mockMvc, ObjectMapper mapper, JdbcTemplate jdbc, ArabicNameNormalizer names,
                 NationalIdHasher hasher, JwtService jwt, String passwordHash, String codeHash) {

        static Tools of(MockMvc mockMvc, ObjectMapper mapper, JdbcTemplate jdbc, ArabicNameNormalizer names,
                        NationalIdHasher hasher, JwtService jwt, PasswordEncoder encoder) {
            return new Tools(mockMvc, mapper, jdbc, names, hasher, jwt, encoder.encode(PASSWORD),
                    encoder.encode(EMAIL_CODE));
        }
    }

    private final Tools tools;
    private final Map<StaffType, Member> members = new EnumMap<>(StaffType.class);

    final long clinic;
    /** Stands in the name (or description) of everyone in this clinic, staff and patients, and nowhere else. */
    final String mark;
    /** A patient with a national ID, a card check, a portal account and a link to this clinic. */
    final long patient;
    final String nationalId;
    /** A file number only this clinic has. */
    final long fileNo;
    final long account;
    final long visit;
    final long disputedVisit;
    /** An allergy of {@link #patient}, whose substance has the {@link #mark}. */
    final long allergy;
    /** The clinic's day, and what {@link #patient} has booked with the doctor on it. */
    final LocalDate today;
    final long appointment;
    /** A file without an ID that waits, and one that is linked to {@link #patient}. */
    final long waitingFile;
    final long linkedFile;
    final Member invited;
    final Member former;
    /** A doctor whose licence waits for the operator, that request, and the request of a verified one. */
    final Member waitingDoctor;
    final long waitingLicence;
    final long verifiedLicence;
    /** The clinic across the street that {@link #account} is linked to as well, and shares with this clinic's doctor. */
    final long otherClinicOfPatient;
    final long share;
    /** What the doctor's newest code holds. No one has answered it. */
    final String shareToken;
    /** Another clinic that waits for the operator; its first administrator hasn't joined. */
    final long waitingClinic;

    ClinicWorld(Tools tools) throws Exception {
        this.tools = tools;
        JdbcTemplate jdbc = tools.jdbc();
        StaffFixtures staff = new StaffFixtures(jdbc);
        PatientFixtures patients = new PatientFixtures(tools.mockMvc(), tools.mapper(), jdbc, tools.names(), tools.hasher());
        VisitFixtures visits = new VisitFixtures(tools.mockMvc(), tools.mapper());
        PortalFixtures portal = new PortalFixtures(tools.mockMvc(), tools.mapper(), jdbc);

        clinic = PlatformFixtures.completeFacility(jdbc, "VERIFIED");
        mark = "World" + clinic + "x";
        for (StaffType type : StaffType.values()) {
            Member member = staff.active(clinic, type);
            members.put(type, member);
            jdbc.update("UPDATE app_user SET password_hash = ? WHERE id = ?", tools.passwordHash(), member.userId());
            jdbc.update("INSERT INTO email_code (user_id, code_hash, expires_at) VALUES (?, ?, now() + interval '1 hour')",
                    member.userId(), tools.codeHash());
        }
        invited = staff.pending(clinic, StaffType.NURSE);
        staff.openInvite(invited);
        former = staff.member(clinic, StaffType.NURSE, "REJECTED", true);
        jdbc.update("UPDATE app_user SET active = false WHERE id = ?", former.userId());
        waitingDoctor = staff.uncheckedDoctor(clinic);
        waitingLicence = staff.licence(waitingDoctor, "PENDING", "2044" + waitingDoctor.userId());
        verifiedLicence = jdbc.queryForObject("SELECT id FROM doctor_licence WHERE app_user_id = ?", Long.class,
                member(StaffType.DOCTOR).userId());

        nationalId = PatientFixtures.nationalId(1980);
        Member desk = member(StaffType.RECEPTIONIST);
        Member doctor = member(StaffType.DOCTOR);
        patient = patients.register(desk.auth(), nationalId, "Mona Ali", "01001234567");
        portal.checkCard(desk, patient, nationalId);
        account = portal.activeAccount(doctor, patient, PortalFixtures.email(), "hash");
        visit = visits.record(doctor.auth(), patient, "Flu");
        disputedVisit = visits.record(doctor.auth(), patient, "Eczema");
        int reported = tools.mockMvc().perform(MockMvcRequestBuilders
                .post("/api/v1/portal/visits/{id}/dispute", disputedVisit)
                .header("Authorization", "Bearer " + patientToken())
                .contentType("application/json").content("{\"reason\":\"I_DID_NOT_ATTEND\"}"))
                .andReturn().getResponse().getStatus();
        require(reported == 201, "The report of a visit was refused: " + reported);
        allergy = new AllergyFixtures(tools.mockMvc(), tools.mapper(), jdbc)
                .added(member(StaffType.NURSE).auth(), patient, "Penicillin " + mark);
        today = new ClinicDay().today();
        appointment = new AppointmentFixtures(tools.mockMvc(), tools.mapper(), jdbc)
                .booked(desk.auth(), AppointmentFixtures.ofFile(doctor, today, patient));
        waitingFile = patients.openWithoutId(doctor.auth(), Map.of("description", "Unknown man " + mark));
        linkedFile = patients.openWithoutId(doctor.auth(), Map.of("description", "Unknown woman " + mark));
        int linked = visits.post(doctor.auth(), "/api/v1/patients/" + linkedFile + "/link", Map.of("main_patient_id", patient))
                .andReturn().getResponse().getStatus();
        require(linked == 200, "Linking two files was refused: " + linked);
        fileNo = 1_000_000 + clinic;
        long samir = patients.insert(clinic, fileNo, "Samir Adel", "01001234568", "M");
        new AppointmentFixtures(tools.mockMvc(), tools.mapper(), jdbc).arrived(desk.auth(), doctor, samir);

        Member across = staff.active(PlatformFixtures.completeFacility(jdbc, "VERIFIED"), StaffType.DOCTOR);
        otherClinicOfPatient = across.facilityId();
        long acrossFile = patients.register(across.auth(), nationalId, "Mona Ali", "01001234567");
        portal.link(account, acrossFile, across);
        visits.record(across.auth(), acrossFile, "Anaemia");
        ShareFixtures shares = new ShareFixtures(tools.mockMvc(), tools.mapper(), jdbc, tools.jwt());
        share = shares.shared(doctor, patient, account, List.of(otherClinicOfPatient));
        shareToken = shares.code(doctor, patient);

        jdbc.update("UPDATE app_user SET full_name = full_name || ' ' || ? WHERE facility_id = ?", mark, clinic);
        jdbc.update("UPDATE person SET full_name = full_name || ' ' || ? WHERE id IN "
                + "(SELECT person_id FROM app_user WHERE facility_id = ?)", mark, clinic);
        jdbc.update("UPDATE patient SET full_name = full_name || ' ' || ? WHERE facility_id = ?", mark, clinic);

        waitingClinic = PlatformFixtures.completeFacility(jdbc, "PENDING");
        staff.openInvite(staff.pending(waitingClinic, StaffType.ADMIN));
    }

    Member member(StaffType type) {
        return members.get(type);
    }

    String token(StaffType type) {
        return token(member(type));
    }

    String token(Member member) {
        return tools.jwt().issueStaff(member.userId(), member.facilityId(), member.personId(), Set.of(member.type()), 0);
    }

    String patientToken() {
        return tools.jwt().issuePatient(account, 0);
    }

    String operatorToken() {
        return tools.jwt().issuePlatformAdmin(PlatformFixtures.seededAdminId(tools.jdbc()));
    }

    private static void require(boolean ok, String otherwise) {
        if (!ok) {
            throw new IllegalStateException(otherwise);
        }
    }
}
