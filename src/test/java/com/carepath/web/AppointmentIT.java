package com.carepath.web;

import static com.carepath.support.AllergyFixtures.atOnce;
import static com.carepath.support.AppointmentFixtures.ofFile;
import static com.carepath.support.AppointmentFixtures.ofName;
import static com.carepath.support.TestAuthentication.staff;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.carepath.appointment.ClinicDay;
import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.AppointmentFixtures;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Booking, the day's list, its steps and moving (APT-1 to 6, 8, 9, 11 to 13). */
@AutoConfigureMockMvc
class AppointmentIT extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    ArabicNameNormalizer names;
    @Autowired
    NationalIdHasher hasher;
    @Autowired
    ClinicDay clinicDay;

    private StaffFixtures staff;
    private PatientFixtures patients;
    private AppointmentFixtures appointments;
    private long clinic;
    private Member mona;
    private Member karim;
    private Member desk;
    private long ahmed;
    private LocalDate today;

    @BeforeEach
    void setUp() {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        appointments = new AppointmentFixtures(mockMvc, mapper, jdbc);
        clinic = staff.verifiedClinic();
        mona = doctor("Dr. Mona Adel");
        karim = doctor("Dr. Karim Wahba");
        desk = staff.active(clinic, StaffType.RECEPTIONIST);
        ahmed = patients.insert(clinic, 12, "Ahmed Ali", "01001234567", "M");
        today = clinicDay.today();
    }

    // --- booking ---------------------------------------------------------------------------------

    @Test
    void theDeskBooks_andTheDoctorSeesTheDay() throws Exception {
        Map<String, Object> first = ofFile(mona, today, ahmed);
        first.put("time", "18:00");
        first.put("note", "  First   visit ");
        appointments.book(desk.auth(), first).andExpect(status().isCreated())
                .andExpect(jsonPath("$.number").value(1)).andExpect(jsonPath("$.status").value("BOOKED"));
        appointments.booked(desk.auth(), ofName(mona, today, " Omar  Adel ", "٠١٠٠ ١٢٣ ٤٥٦٨"));

        JsonNode day = appointments.read(appointments.day(mona.auth(), mona.userId(), null), 200);
        assertThat(day.path("day").asString()).isEqualTo(today.toString());
        assertThat(day.path("today").asString()).isEqualTo(today.toString());
        List<JsonNode> rows = day.path("appointments").valueStream().toList();
        assertThat(rows).hasSize(2);
        JsonNode one = rows.get(0);
        assertThat(one.path("number").asInt()).isEqualTo(1);
        assertThat(one.path("time").asString()).isEqualTo("18:00");
        assertThat(one.path("full_name").asString()).isEqualTo("Ahmed Ali");
        assertThat(one.path("patient_id").asLong()).isEqualTo(ahmed);
        assertThat(one.path("file_no").asLong()).isEqualTo(12);
        assertThat(one.path("note").asString()).isEqualTo("First visit");
        // APT-13: a file's mobile stays in the file; someone without one can't be called otherwise.
        assertThat(one.path("phone_last4").asString()).isEqualTo("4567");
        assertThat(one.has("phone")).isFalse();
        JsonNode two = rows.get(1);
        assertThat(two.path("number").asInt()).isEqualTo(2);
        assertThat(two.has("time")).isFalse();
        assertThat(two.has("patient_id")).isFalse();
        assertThat(two.path("full_name").asString()).isEqualTo("Omar Adel");
        assertThat(two.path("phone").asString()).isEqualTo("01001234568");
    }

    @Test
    void eachDoctorAndDay_countsFromOne() throws Exception {
        for (Map<String, Object> body : List.of(ofFile(mona, today, ahmed), ofFile(karim, today, ahmed),
                ofFile(mona, today.plusDays(1), ahmed))) {
            appointments.book(desk.auth(), body).andExpect(status().isCreated()).andExpect(jsonPath("$.number").value(1));
        }
    }

    /** Review Focus 1. */
    @Test
    void twoDesksAtOnce_getTwoNumbers() throws Exception {
        assertThat(atOnce(() -> appointments.book(desk.auth(), ofFile(mona, today, ahmed)),
                () -> appointments.book(desk.auth(), ofName(mona, today, "Omar Adel", "01001234568"))))
                .containsExactly(201, 201);
        assertThat(appointments.list(desk.auth(), mona, today)).extracting(row -> row.path("number").asInt())
                .containsExactly(1, 2);
    }

    /** A double press, or two desks for one caller. */
    @Test
    void theSamePatientAtOnce_isBookedOnce() throws Exception {
        assertThat(atOnce(() -> appointments.book(desk.auth(), ofFile(mona, today, ahmed)),
                () -> appointments.book(desk.auth(), ofFile(mona, today, ahmed)))).containsExactlyInAnyOrder(201, 409);
        assertThat(appointments.rows(clinic)).isEqualTo(1);
    }

    @Test
    void oneOpenAppointmentEach_forADoctorAndDay() throws Exception {
        long first = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        appointments.booked(desk.auth(), ofName(mona, today, "منى أحمد", "01001234568"));

        refused(appointments.book(desk.auth(), ofFile(mona, today, ahmed)), 409, "APPOINTMENT_EXISTS");
        refused(appointments.book(desk.auth(), ofName(mona, today, "مني احمد", "01001234568")), 409, "APPOINTMENT_EXISTS");
        // A mother who books for two: one mobile, two names.
        appointments.booked(desk.auth(), ofName(mona, today, "ياسين أحمد", "01001234568"));
        appointments.step(desk.auth(), first, "BOOKED", "CANCELLED").andExpect(status().isOk());
        appointments.book(desk.auth(), ofFile(mona, today, ahmed)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.number").value(4));
        refused(appointments.step(desk.auth(), first, "CANCELLED", "BOOKED"), 409, "APPOINTMENT_EXISTS");
    }

    @Test
    void theDay_isFromTodayToAYearAhead() throws Exception {
        for (LocalDate wrong : List.of(today.minusDays(1), today.plusYears(1).plusDays(1), LocalDate.of(9999, 1, 1))) {
            refused(appointments.book(desk.auth(), ofFile(mona, wrong, ahmed)), 400, "APPOINTMENT_DAY_INVALID");
        }
        appointments.booked(desk.auth(), ofFile(mona, today.plusYears(1), ahmed));
        assertThat(appointments.rows(clinic)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1899-01-01", "9999-12-31", "+999999999-12-31"})
    void aDayNobodyWorks_isRefused(String day) throws Exception {
        refused(appointments.day(desk.auth(), mona.userId(), day), 400, "APPOINTMENT_DAY_INVALID");
    }

    @Test
    void aFullList_takesNoMore() throws Exception {
        jdbc.update("INSERT INTO appointment_counter (facility_id, doctor_id, day, last_number) VALUES (?, ?, ?, 199)",
                clinic, mona.userId(), today);
        appointments.book(desk.auth(), ofFile(mona, today, ahmed)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.number").value(200));
        refused(appointments.book(desk.auth(), ofName(mona, today, "Omar Adel", "01001234568")), 409, "APPOINTMENT_LIST_FULL");
    }

    @Test
    void aBooking_isForAFileOrAName_andHoldsNoLongNumber() throws Exception {
        Map<String, Object> both = ofFile(mona, today, ahmed);
        both.put("full_name", "Ahmed Ali");
        Map<String, Object> neither = ofFile(mona, today, ahmed);
        neither.remove("patient_id");
        Map<String, Object> idInNote = ofFile(mona, today, ahmed);
        idInNote.put("note", "ID 29001150100018");
        Map<String, Object> longNote = ofFile(mona, today, ahmed);
        longNote.put("note", "x".repeat(301));
        Map<String, Object> badTime = ofFile(mona, today, ahmed);
        badTime.put("time", "25:00");
        Map<String, Object> seconds = ofFile(mona, today, ahmed);
        seconds.put("time", "18:00:30");
        for (Map<String, Object> wrong : List.of(both, neither, idInNote, longNote, badTime, seconds,
                ofName(mona, today, "29001150100018", "01001234567"), ofName(mona, today, "Omar Adel", "0862345678"),
                ofName(mona, today, "O", "01001234567"), ofName(mona, today, "Omar Adel", null))) {
            appointments.book(desk.auth(), wrong).andExpect(status().isBadRequest());
        }
        assertThat(appointments.rows(clinic)).isZero();
    }

    // --- who (APT-1) -------------------------------------------------------------------------------

    @Test
    void aNurse_doesWhatTheDeskDoes() throws Exception {
        Member nurse = staff.active(clinic, StaffType.NURSE);
        long id = appointments.booked(nurse.auth(), ofFile(mona, today, ahmed));
        appointments.step(nurse.auth(), id, "BOOKED", "WAITING").andExpect(status().isOk());
        appointments.move(nurse.auth(), id, "WAITING", karim, today, null).andExpect(status().isOk());
        assertThat(appointments.list(nurse.auth(), karim, today)).hasSize(1);
    }

    @Test
    void anAdministrator_is403() throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        for (ResultActions answer : everyCall(staff.active(clinic, StaffType.ADMIN).auth(), id)) {
            answer.andExpect(status().isForbidden());
        }
        assertThat(appointments.status(id)).isEqualTo("BOOKED");
    }

    /** The token still says receptionist. */
    @Test
    void someoneWhoseRoleWasTakenAway_is403() throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", desk.grantId());
        for (ResultActions answer : everyCall(desk.auth(), id)) {
            answer.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("DESK_GRANT_REQUIRED"));
        }
        assertThat(appointments.status(id)).isEqualTo("BOOKED");
    }

    /** Review Focus 4. */
    @Test
    void aDoctor_hasOnlyTheirOwnList() throws Exception {
        long theirs = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));

        assertThat(appointments.read(appointments.doctors(karim.auth()), 200).valueStream())
                .extracting(d -> d.path("id").asLong()).containsExactly(karim.userId());
        refused(appointments.day(karim.auth(), mona.userId(), today), 404, "APPOINTMENT_DOCTOR_NOT_FOUND");
        refused(appointments.book(karim.auth(), ofName(mona, today, "Omar Adel", "01001234568")), 404,
                "APPOINTMENT_DOCTOR_NOT_FOUND");
        refused(appointments.step(karim.auth(), theirs, "BOOKED", "CANCELLED"), 404, "APPOINTMENT_NOT_FOUND");
        refused(appointments.move(karim.auth(), theirs, "BOOKED", karim, today, null), 404, "APPOINTMENT_NOT_FOUND");
        long own = appointments.booked(karim.auth(), ofFile(karim, today, ahmed));
        refused(appointments.move(karim.auth(), own, "BOOKED", mona, today, null), 404, "APPOINTMENT_DOCTOR_NOT_FOUND");
        assertThat(appointments.status(theirs)).isEqualTo("BOOKED");
        assertThat(appointments.list(desk.auth(), karim, today)).hasSize(1);
        // Someone who is a doctor and at the desk works with every list.
        staff.grant(karim, StaffType.RECEPTIONIST, "ACTIVE");
        RequestPostProcessor both = staff(karim.userId(), karim.personId(), clinic, StaffType.DOCTOR, StaffType.RECEPTIONIST);
        assertThat(appointments.list(both, mona, today)).hasSize(1);
    }

    @Test
    void anotherClinic_is404() throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        long otherClinic = staff.verifiedClinic();
        Member stranger = staff.active(otherClinic, StaffType.RECEPTIONIST);
        Member theirDoctor = staff.active(otherClinic, StaffType.DOCTOR);
        long theirPatient = patients.insert(otherClinic, 1, "Salma Nour", "01001234569", "F");

        refused(appointments.day(stranger.auth(), mona.userId(), today), 404, "APPOINTMENT_DOCTOR_NOT_FOUND");
        refused(appointments.step(stranger.auth(), id, "BOOKED", "CANCELLED"), 404, "APPOINTMENT_NOT_FOUND");
        refused(appointments.move(stranger.auth(), id, "BOOKED", theirDoctor, today, null), 404, "APPOINTMENT_NOT_FOUND");
        refused(appointments.book(desk.auth(), ofFile(theirDoctor, today, ahmed)), 404, "APPOINTMENT_DOCTOR_NOT_FOUND");
        refused(appointments.move(desk.auth(), id, "BOOKED", theirDoctor, today, null), 404, "APPOINTMENT_DOCTOR_NOT_FOUND");
        refused(appointments.book(desk.auth(), ofFile(mona, today, theirPatient)), 404, "PATIENT_NOT_FOUND");
        long byName = appointments.booked(desk.auth(), ofName(mona, today, "Omar Adel", "01001234568"));
        refused(appointments.arrive(desk.auth(), byName, theirPatient), 404, "PATIENT_NOT_FOUND");
        assertThat(appointments.status(id)).isEqualTo("BOOKED");
        assertThat(appointments.logged(theirPatient)).isEmpty();
    }

    // --- the doctors -------------------------------------------------------------------------------

    @Test
    void theDoctors_byName() throws Exception {
        staff.pending(clinic, StaffType.DOCTOR);
        staff.active(clinic, StaffType.ADMIN);
        JsonNode doctors = appointments.read(appointments.doctors(desk.auth()), 200);
        assertThat(doctors.valueStream()).extracting(d -> d.path("name").asString())
                .containsExactly("Dr. Karim Wahba", "Dr. Mona Adel");
        assertThat(doctors.get(0).path("id").asLong()).isEqualTo(karim.userId());
        assertThat(doctors.get(0).path("specialty").asString()).isEqualTo("General Practice");
        assertThat(doctors.get(0).path("active").asBoolean()).isTrue();
    }

    /** APT-11: their patients must still be found, and moved. */
    @Test
    void aDoctorWhoLeft_isShownUntilTheirListIsEmpty() throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today.plusDays(3), ahmed));
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", mona.grantId());
        jdbc.update("UPDATE app_user SET active = false WHERE id = ?", mona.userId());

        JsonNode doctors = appointments.read(appointments.doctors(desk.auth()), 200);
        assertThat(doctors.valueStream()).extracting(d -> d.path("name").asString(), d -> d.path("active").asBoolean())
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Dr. Karim Wahba", true),
                        org.assertj.core.groups.Tuple.tuple("Dr. Mona Adel", false));
        assertThat(appointments.list(desk.auth(), mona, today.plusDays(3))).hasSize(1);
        refused(appointments.book(desk.auth(), ofName(mona, today, "Omar Adel", "01001234568")), 404,
                "APPOINTMENT_DOCTOR_NOT_FOUND");
        refused(appointments.move(desk.auth(), id, "BOOKED", mona, today, null), 404, "APPOINTMENT_DOCTOR_NOT_FOUND");
        appointments.move(desk.auth(), id, "BOOKED", karim, today.plusDays(3), null).andExpect(status().isOk());
        assertThat(appointments.read(appointments.doctors(desk.auth()), 200)).hasSize(1);
    }

    // --- the steps (APT-5, APT-6) --------------------------------------------------------------------

    @Test
    void theDayOfAPatient() throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        String[] steps = {"BOOKED", "WAITING", "WITH_DOCTOR", "WAITING", "BOOKED", "NO_SHOW", "WAITING", "CANCELLED",
                "BOOKED", "WAITING", "WITH_DOCTOR", "DONE", "WITH_DOCTOR", "DONE"};
        for (int i = 1; i < steps.length; i++) {
            appointments.step(mona.auth(), id, steps[i - 1], steps[i]).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value(steps[i])).andExpect(jsonPath("$.number").value(1));
        }
        refused(appointments.step(mona.auth(), id, "DONE", "WAITING"), 400, "APPOINTMENT_STEP_INVALID");
    }

    @ParameterizedTest
    @CsvSource({"BOOKED,DONE", "BOOKED,WITH_DOCTOR", "BOOKED,BOOKED"})
    void otherSteps_areRefused(String from, String to) throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        refused(appointments.step(desk.auth(), id, from, to), 400, "APPOINTMENT_STEP_INVALID");
        assertThat(appointments.status(id)).isEqualTo("BOOKED");
    }

    /** Review Focus 2. */
    @Test
    void whoeverComesSecond_isTold() throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        int seen = appointments.version(id);
        assertThat(atOnce(() -> appointments.stepSeen(desk.auth(), id, seen, "CANCELLED"),
                () -> appointments.stepSeen(mona.auth(), id, seen, "WAITING"))).containsExactlyInAnyOrder(200, 409);
        String now = appointments.status(id);
        refused(appointments.stepSeen(desk.auth(), id, seen, "NO_SHOW"), 409, "APPOINTMENT_CHANGED");
        refused(appointments.moveSeen(desk.auth(), id, seen, karim, today, null), 409, "APPOINTMENT_CHANGED");
        assertThat(appointments.status(id)).isEqualTo(now);
    }

    /** Review Focus 2, where the state is the same before and after: a move leaves it Booked. */
    @Test
    void aMovedAppointment_isNotChangedFromAnOldScreen() throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        int seen = appointments.version(id);
        appointments.move(desk.auth(), id, "BOOKED", mona, today.plusDays(1), "18:00").andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(seen + 1));
        refused(appointments.stepSeen(mona.auth(), id, seen, "CANCELLED"), 409, "APPOINTMENT_CHANGED");
        refused(appointments.moveSeen(mona.auth(), id, seen, mona, today, "20:00"), 409, "APPOINTMENT_CHANGED");
        // Only the time, then back and forth: the same state each time.
        int moved = appointments.version(id);
        appointments.move(desk.auth(), id, "BOOKED", mona, today.plusDays(1), "19:00").andExpect(status().isOk());
        refused(appointments.stepSeen(mona.auth(), id, moved, "CANCELLED"), 409, "APPOINTMENT_CHANGED");
        JsonNode row = appointments.list(desk.auth(), mona, today.plusDays(1)).getFirst();
        assertThat(row.path("status").asString()).isEqualTo("BOOKED");
        assertThat(row.path("time").asString()).isEqualTo("19:00");
        assertThat(row.path("version").asInt()).isEqualTo(appointments.version(id));
    }

    /** "Done" pressed for the wrong line goes back, on the day itself, and only if they aren't on the list again. */
    @Test
    void done_canBeUndoneOnTheDay() throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        appointments.step(desk.auth(), id, "BOOKED", "WAITING").andExpect(status().isOk());
        appointments.step(desk.auth(), id, "WAITING", "WITH_DOCTOR").andExpect(status().isOk());
        appointments.step(desk.auth(), id, "WITH_DOCTOR", "DONE").andExpect(status().isOk());
        appointments.backdate(id, today.minusDays(1));
        refused(appointments.step(desk.auth(), id, "DONE", "WITH_DOCTOR"), 409, "APPOINTMENT_NOT_TODAY");
        appointments.backdate(id, today);
        long again = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        refused(appointments.step(desk.auth(), id, "DONE", "WITH_DOCTOR"), 409, "APPOINTMENT_EXISTS");
        appointments.step(desk.auth(), again, "BOOKED", "CANCELLED").andExpect(status().isOk());
        appointments.step(desk.auth(), id, "DONE", "WITH_DOCTOR").andExpect(status().isOk());
    }

    @Test
    void someoneNew_arrivesWithAFile() throws Exception {
        long id = appointments.booked(desk.auth(), ofName(mona, today, "Omar Adel", "01001234568"));
        refused(appointments.step(desk.auth(), id, "BOOKED", "WAITING"), 409, "APPOINTMENT_NEEDS_FILE");
        long omar = patients.register(desk.auth(), PatientFixtures.nationalId(1985), "Omar Adel Nabil", "01001234568");

        appointments.arrive(desk.auth(), id, omar).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING")).andExpect(jsonPath("$.patient_id").value(omar))
                .andExpect(jsonPath("$.full_name").value("Omar Adel Nabil")).andExpect(jsonPath("$.phone").doesNotExist());
        assertThat(jdbc.queryForMap("SELECT full_name, phone FROM appointment WHERE id = ?", id))
                .containsEntry("full_name", null).containsEntry("phone", null);
        // Undone, the file stays.
        appointments.step(desk.auth(), id, "WAITING", "BOOKED").andExpect(status().isOk())
                .andExpect(jsonPath("$.patient_id").value(omar));
    }

    @Test
    void aFile_isNamedOnlyOnArrival_andOnlyOnceInADay() throws Exception {
        long sara = patients.insert(clinic, 13, "Sara Hassan", "01001234569", "F");
        long saras = appointments.booked(desk.auth(), ofFile(mona, today, sara));
        long byName = appointments.booked(desk.auth(), ofName(mona, today, "Sara Hassan", "01001234569"));
        refused(appointments.arrive(desk.auth(), byName, sara), 409, "APPOINTMENT_EXISTS");
        refused(appointments.post(desk.auth(), AppointmentFixtures.PATH + "/" + byName + "/status",
                Map.of("version", 1, "to", "CANCELLED", "patient_id", ahmed)), 400, "APPOINTMENT_STEP_INVALID");
        appointments.arrive(desk.auth(), saras, sara).andExpect(status().isOk());
    }

    /** Two patients of one name, and the desk took the wrong file: they keep their turn, and both files say so. */
    @Test
    void aWrongFile_isPutRightOnArrival() throws Exception {
        long id = appointments.booked(desk.auth(), ofName(mona, today, "Omar Adel", "01001234568"));
        long right = patients.insert(clinic, 14, "Omar Adel", "01001234568", "M");
        appointments.arrive(desk.auth(), id, ahmed).andExpect(status().isOk());
        appointments.step(desk.auth(), id, "WAITING", "BOOKED").andExpect(status().isOk());
        appointments.arrive(desk.auth(), id, right).andExpect(status().isOk())
                .andExpect(jsonPath("$.patient_id").value(right)).andExpect(jsonPath("$.number").value(1));
        assertThat(appointments.logged(ahmed)).hasSize(3).containsOnly("CHANGE_APPOINTMENT");
        assertThat(appointments.logged(right)).containsExactly("CHANGE_APPOINTMENT");
    }

    @Test
    void arrivalAndNoShow_waitForTheDay() throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today.plusDays(1), ahmed));
        refused(appointments.step(desk.auth(), id, "BOOKED", "WAITING"), 409, "APPOINTMENT_NOT_TODAY");
        refused(appointments.step(desk.auth(), id, "BOOKED", "NO_SHOW"), 409, "APPOINTMENT_NOT_TODAY");
        appointments.backdate(id, today.minusDays(1));
        refused(appointments.step(desk.auth(), id, "BOOKED", "WAITING"), 409, "APPOINTMENT_NOT_TODAY");
        appointments.step(desk.auth(), id, "BOOKED", "NO_SHOW").andExpect(status().isOk());
    }

    /** EMG: an emergency file that was linked to the patient's own. */
    @Test
    void aLinkedFile_isNotBooked_andShowsAsThePatients() throws Exception {
        long main = patients.register(desk.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234560");
        long emergency = patients.openWithoutId(mona.auth(), Map.of("description", "Blue shirt"));
        long id = appointments.booked(desk.auth(), ofFile(mona, today, emergency));
        assertThat(appointments.list(desk.auth(), mona, today).getFirst().has("full_name")).isFalse();
        appointments.post(mona.auth(), "/api/v1/patients/" + emergency + "/link", Map.of("main_patient_id", main))
                .andExpect(status().isOk());

        refused(appointments.book(desk.auth(), ofFile(karim, today, emergency)), 409, "PATIENT_FILE_LINKED");
        JsonNode row = appointments.list(desk.auth(), mona, today).getFirst();
        assertThat(row.path("patient_id").asLong()).isEqualTo(main);
        assertThat(row.path("full_name").asString()).isEqualTo("Mona Ali");
        // The patient's own file and the linked one are one patient (APT-9).
        refused(appointments.book(desk.auth(), ofFile(mona, today, main)), 409, "APPOINTMENT_EXISTS");
        appointments.step(desk.auth(), id, "BOOKED", "WAITING").andExpect(status().isOk());
    }

    // --- moving (APT-8) ------------------------------------------------------------------------------

    @Test
    void anotherDayOrDoctor_givesANewNumber() throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        appointments.booked(desk.auth(), ofName(mona, today.plusDays(1), "Omar Adel", "01001234568"));

        appointments.move(desk.auth(), id, "BOOKED", mona, today, "19:30").andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value(1)).andExpect(jsonPath("$.time").value("19:30"));
        appointments.move(desk.auth(), id, "BOOKED", mona, today.plusDays(1), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value(2)).andExpect(jsonPath("$.time").doesNotExist());
        // Its first number isn't given again.
        appointments.book(desk.auth(), ofName(mona, today, "Omar Adel", "01001234568"))
                .andExpect(jsonPath("$.number").value(2));
        refused(appointments.move(desk.auth(), id, "BOOKED", mona, today.minusDays(1), null), 400, "APPOINTMENT_DAY_INVALID");
    }

    @Test
    void whoIsWaiting_waitsForAnotherDoctor_butNotForAnotherDay() throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        appointments.step(desk.auth(), id, "BOOKED", "WAITING").andExpect(status().isOk());
        appointments.move(desk.auth(), id, "WAITING", karim, today, null).andExpect(jsonPath("$.status").value("WAITING"));
        appointments.move(desk.auth(), id, "WAITING", karim, today.plusDays(1), null)
                .andExpect(jsonPath("$.status").value("BOOKED"));
        appointments.backdate(id, today);
        appointments.step(desk.auth(), id, "BOOKED", "NO_SHOW").andExpect(status().isOk());
        appointments.move(desk.auth(), id, "NO_SHOW", karim, today.plusDays(2), null)
                .andExpect(jsonPath("$.status").value("BOOKED"));
    }

    @Test
    void whatIsOver_isNotMoved_norOntoTheSamePatient() throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        appointments.booked(desk.auth(), ofFile(karim, today, ahmed));
        refused(appointments.move(desk.auth(), id, "BOOKED", karim, today, null), 409, "APPOINTMENT_EXISTS");
        appointments.step(desk.auth(), id, "BOOKED", "CANCELLED").andExpect(status().isOk());
        refused(appointments.move(desk.auth(), id, "CANCELLED", mona, today.plusDays(1), null), 400, "APPOINTMENT_STEP_INVALID");
        // A refused move gives its number back.
        appointments.book(desk.auth(), ofName(karim, today, "Omar Adel", "01001234568"))
                .andExpect(jsonPath("$.number").value(2));
    }

    // --- the access log (APT-12) -----------------------------------------------------------------------

    /** Review Focus 5. */
    @Test
    void theLog_hasOneRowForEachReaderAndDay_howeverOftenThePageReads() throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        appointments.step(desk.auth(), id, "BOOKED", "WAITING").andExpect(status().isOk());
        for (int i = 0; i < 3; i++) {
            appointments.list(desk.auth(), mona, today);
            appointments.list(mona.auth(), mona, today);
        }
        assertThat(appointments.logged(ahmed)).containsExactly("CHANGE_APPOINTMENT", "CHANGE_APPOINTMENT",
                "SEARCH_RESULT_SHOWN", "SEARCH_RESULT_SHOWN");
        // Yesterday's row doesn't stand for today.
        long sara = patients.insert(clinic, 13, "Sara Hassan", "01001234569", "F");
        appointments.booked(desk.auth(), ofFile(karim, today, sara));
        jdbc.update("INSERT INTO access_log (facility_id, user_id, patient_id, action, \"timestamp\") "
                + "VALUES (?, ?, ?, 'SEARCH_RESULT_SHOWN', ?)", clinic, desk.userId(), sara,
                ClinicDay.startOf(today).minusSeconds(1));
        appointments.list(desk.auth(), karim, today);
        assertThat(appointments.logged(sara)).containsExactly("CHANGE_APPOINTMENT", "SEARCH_RESULT_SHOWN", "SEARCH_RESULT_SHOWN");
    }

    // ------------------------------------------------------------------

    private Member doctor(String name) {
        Member member = staff.active(clinic, StaffType.DOCTOR);
        jdbc.update("UPDATE app_user SET full_name = ? WHERE id = ?", name, member.userId());
        return member;
    }

    private List<ResultActions> everyCall(RequestPostProcessor by, long id) throws Exception {
        return List.of(appointments.doctors(by), appointments.day(by, mona.userId(), today),
                appointments.book(by, new HashMap<>(ofName(mona, today, "Omar Adel", "01001234568"))),
                appointments.step(by, id, "BOOKED", "CANCELLED"), appointments.move(by, id, "BOOKED", karim, today, null));
    }

    private static void refused(ResultActions answer, int status, String code) throws Exception {
        answer.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }
}
