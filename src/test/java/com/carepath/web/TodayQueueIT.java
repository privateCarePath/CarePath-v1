package com.carepath.web;

import static com.carepath.support.AllergyFixtures.atOnce;
import static com.carepath.support.AppointmentFixtures.ofFile;
import static com.carepath.support.AppointmentFixtures.ofName;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.IntStream;

import com.carepath.appointment.ClinicDay;
import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.AppointmentFixtures;
import com.carepath.support.IntegrationTest;
import com.carepath.support.PatientFixtures;
import com.carepath.support.StaffFixtures.Member;
import com.carepath.support.StaffFixtures;
import com.carepath.support.VisitFixtures;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The day's queue: walk-ins, "Next", one patient inside, the licence and what is kept of each step (QUE-1 to 11). */
@AutoConfigureMockMvc
class TodayQueueIT extends IntegrationTest {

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
    @Autowired
    PlatformTransactionManager transactions;

    private StaffFixtures staff;
    private PatientFixtures patients;
    private AppointmentFixtures appointments;
    private VisitFixtures visits;
    private long clinic;
    private Member mona;
    private Member karim;
    private Member desk;
    private Member nurse;
    private long ahmed;
    private long sara;
    private long omar;
    private LocalDate today;

    @BeforeEach
    void setUp() throws Exception {
        staff = new StaffFixtures(jdbc);
        patients = new PatientFixtures(mockMvc, mapper, jdbc, names, hasher);
        appointments = new AppointmentFixtures(mockMvc, mapper, jdbc);
        visits = new VisitFixtures(mockMvc, mapper);
        clinic = staff.verifiedClinic();
        mona = staff.active(clinic, StaffType.DOCTOR);
        karim = staff.active(clinic, StaffType.DOCTOR);
        desk = staff.active(clinic, StaffType.RECEPTIONIST);
        nurse = staff.active(clinic, StaffType.NURSE);
        // Through the API: it makes the clinic's file counter, whose lock arrivals take.
        ahmed = patients.register(desk.auth(), PatientFixtures.nationalId(1975), "Ahmed Ali", "01001234567");
        sara = patients.insert(clinic, 1002, "Sara Hassan", "01001234568", "F");
        omar = patients.insert(clinic, 1003, "Omar Adel", "01001234569", "M");
        today = clinicDay.today();
    }

    // --- walk-ins (QUE-3, QUE-4) ---------------------------------------------------------------------

    @Test
    void aWalkIn_getsANumberAndWaits_inOneStep() throws Exception {
        appointments.booked(desk.auth(), ofName(mona, today, "Laila Nour", "01001234570"));
        appointments.walkIn(desk.auth(), mona, ahmed).andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value(2)).andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.arrived_at").isNotEmpty()).andExpect(jsonPath("$.called_at").doesNotExist());
        // A doctor alone, without a desk.
        appointments.walkIn(mona.auth(), mona, sara).andExpect(status().isOk()).andExpect(jsonPath("$.number").value(3));
        refused(appointments.walkIn(mona.auth(), karim, omar), 404, "APPOINTMENT_DOCTOR_NOT_FOUND");
        refused(appointments.walkIn(desk.auth(), mona, 999_999_999L), 404, "PATIENT_NOT_FOUND");
    }

    @Test
    void whoeverIsBookedToday_keepsTheirNumber() throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        appointments.arrived(desk.auth(), mona, sara);
        appointments.walkIn(desk.auth(), mona, ahmed).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.number").value(1)).andExpect(jsonPath("$.status").value("WAITING"));
        refused(appointments.walkIn(desk.auth(), mona, ahmed), 409, "APPOINTMENT_EXISTS");
        assertThat(appointments.rows(clinic)).isEqualTo(2);
        assertThat(appointments.steps(id)).containsExactly(">BOOKED", "BOOKED>WAITING");
    }

    @Test
    void fiftyAtOnce_getOneToFifty() throws Exception {
        List<Long> fifty = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            fifty.add(patients.insert(clinic, 2000 + i, "Patient " + i, "010012" + (10000 + i), "F"));
        }
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            List<Future<Integer>> answers = pool.invokeAll(fifty.stream().map(patient -> (Callable<Integer>) () ->
                    appointments.read(appointments.walkIn(desk.auth(), mona, patient), 200).path("number").asInt()).toList());
            List<Integer> numbers = new ArrayList<>();
            for (Future<Integer> answer : answers) {
                numbers.add(answer.get());
            }
            assertThat(numbers).containsExactlyInAnyOrderElementsOf(IntStream.rangeClosed(1, 50).boxed().toList());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theSamePatientTwiceAtOnce_waitsOnce() throws Exception {
        assertThat(atOnce(() -> appointments.walkIn(desk.auth(), mona, ahmed),
                () -> appointments.walkIn(nurse.auth(), mona, ahmed))).containsExactlyInAnyOrder(200, 409);
        assertThat(atOnce(() -> appointments.walkIn(desk.auth(), mona, sara),
                () -> appointments.walkIn(nurse.auth(), karim, sara))).containsExactlyInAnyOrder(200, 409);
        assertThat(appointments.rows(clinic)).isEqualTo(2);
    }

    /** Booked with two doctors is fine; waiting for both isn't. */
    @Test
    void aPatient_waitsForOneDoctorAtATime() throws Exception {
        long monas = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        long karims = appointments.booked(desk.auth(), ofFile(karim, today, ahmed));
        appointments.step(desk.auth(), monas, "BOOKED", "WAITING").andExpect(status().isOk());
        refused(appointments.step(desk.auth(), karims, "BOOKED", "WAITING"), 409, "APPOINTMENT_ELSEWHERE");
        refused(appointments.walkIn(desk.auth(), karim, ahmed), 409, "APPOINTMENT_ELSEWHERE");
        appointments.callNext(desk.auth(), mona).andExpect(status().isOk());
        refused(appointments.walkIn(desk.auth(), karim, ahmed), 409, "APPOINTMENT_ELSEWHERE");
        appointments.step(desk.auth(), monas, "WITH_DOCTOR", "DONE").andExpect(status().isOk());
        appointments.walkIn(desk.auth(), karim, ahmed).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(karims));
        // Undoing Done would put them in two places.
        refused(appointments.step(desk.auth(), monas, "DONE", "WITH_DOCTOR"), 409, "APPOINTMENT_ELSEWHERE");
    }

    @Test
    void linkedFiles_areOnePatient() throws Exception {
        long main = patients.register(desk.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234560");
        long emergency = patients.openWithoutId(mona.auth(), Map.of("description", "Blue shirt"));
        long id = appointments.arrived(desk.auth(), mona, emergency);
        appointments.post(mona.auth(), "/api/v1/patients/" + emergency + "/link", Map.of("main_patient_id", main))
                .andExpect(status().isOk());
        refused(appointments.walkIn(desk.auth(), mona, emergency), 409, "PATIENT_FILE_LINKED");
        refused(appointments.walkIn(desk.auth(), mona, main), 409, "APPOINTMENT_EXISTS");
        refused(appointments.walkIn(desk.auth(), karim, main), 409, "APPOINTMENT_ELSEWHERE");
        // The visit goes into the patient's own file and still closes the turn.
        appointments.callNext(mona.auth(), mona).andExpect(status().isOk());
        visits.record(mona.auth(), main, "Flu");
        assertThat(appointments.status(id)).isEqualTo("DONE");
    }

    /** Booked with two doctors, and two desks press "Arrived" at the same moment. */
    @Test
    void twoBookingsOfAPatient_arriveOnce() throws Exception {
        long monas = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        long karims = appointments.booked(desk.auth(), ofFile(karim, today, ahmed));
        for (int round = 0; round < 10; round++) {
            assertThat(atOnce(() -> appointments.step(desk.auth(), monas, "BOOKED", "WAITING"),
                    () -> appointments.step(nurse.auth(), karims, "BOOKED", "WAITING"))).as("round " + round)
                    .containsExactlyInAnyOrder(200, 409);
            long arrived = appointments.status(monas).equals("WAITING") ? monas : karims;
            appointments.step(desk.auth(), arrived, "WAITING", "BOOKED").andExpect(status().isOk());
        }
    }

    /** A doctor is linking two files, and one of them waits; the other arrives meanwhile. */
    @Test
    void anArrival_waitsForALinkThatIsBeingMade() throws Exception {
        long main = patients.register(desk.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234560");
        long emergency = patients.openWithoutId(mona.auth(), Map.of("description", "Blue shirt"));
        appointments.arrived(desk.auth(), mona, emergency);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<ResultActions> arrival = new TransactionTemplate(transactions).execute(tx -> {
                jdbc.queryForList("SELECT 1 FROM patient_file_counter WHERE facility_id = ? FOR UPDATE", clinic);
                jdbc.update("UPDATE patient SET main_patient_id = ? WHERE id = ?", main, emergency);
                Future<ResultActions> walkIn = pool.submit(() -> appointments.walkIn(desk.auth(), karim, main));
                assertThatThrownBy(() -> walkIn.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                return walkIn;
            });
            refused(arrival.get(10, TimeUnit.SECONDS), 409, "APPOINTMENT_ELSEWHERE");
        } finally {
            pool.shutdownNow();
        }
    }

    // --- another file for someone who waits ----------------------------------------------------------

    /** Two patients of one name. The turn stays, and so does everything known of it. */
    @Test
    void aWrongFile_isSwappedWhileTheyWait() throws Exception {
        long id = appointments.arrived(desk.auth(), mona, ahmed);
        long other = appointments.arrived(desk.auth(), mona, omar);
        appointments.callNext(mona.auth(), mona).andExpect(status().isOk());
        appointments.step(mona.auth(), id, "WITH_DOCTOR", "WAITING").andExpect(status().isOk());
        String since = row(id).path("arrived_at").asString();
        swap(id, sara).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.number").value(1)).andExpect(jsonPath("$.patient_id").value(sara))
                .andExpect(jsonPath("$.arrived_at").value(since));
        assertThat(next()).isEqualTo(other);
        assertThat(appointments.logged(ahmed).getLast()).isEqualTo("CHANGE_APPOINTMENT");
        assertThat(appointments.logged(sara)).contains("CHANGE_APPOINTMENT");
    }

    /** They are in the room: whatever is refused, they stay on the list. */
    @Test
    void aSwapThatIsRefused_leavesThemWaiting() throws Exception {
        long id = appointments.arrived(desk.auth(), mona, ahmed);
        appointments.arrived(desk.auth(), karim, sara);
        appointments.booked(desk.auth(), ofFile(mona, today, omar));
        int version = appointments.version(id);
        refused(swap(id, sara), 409, "APPOINTMENT_ELSEWHERE");
        refused(swap(id, omar), 409, "APPOINTMENT_EXISTS");
        refused(appointments.stepSeen(desk.auth(), id, version, "WAITING"), 400, "APPOINTMENT_STEP_INVALID");
        assertThat(appointments.status(id)).isEqualTo("WAITING");
        assertThat(appointments.version(id)).isEqualTo(version);
        // A licence is about arriving and being called. This is neither.
        withdrawLicence();
        swap(id, patients.insert(clinic, 1004, "Ahmed Ali", "01001234571", "M")).andExpect(status().isOk());
    }

    // --- next (QUE-5, QUE-6) -------------------------------------------------------------------------

    @Test
    void next_isTheLowestNumberWaiting_andThePageSaysWho() throws Exception {
        long booked = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        long first = appointments.arrived(desk.auth(), mona, sara);
        assertThat(next()).isEqualTo(first);
        // Came later, with a lower number.
        appointments.step(desk.auth(), booked, "BOOKED", "WAITING").andExpect(status().isOk());
        assertThat(next()).isEqualTo(booked);
        appointments.callNext(nurse.auth(), mona).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(booked))
                .andExpect(jsonPath("$.status").value("WITH_DOCTOR")).andExpect(jsonPath("$.called_at").isNotEmpty());
        assertThat(next()).isEqualTo(first);
        refused(appointments.callNext(karim.auth(), mona), 404, "APPOINTMENT_DOCTOR_NOT_FOUND");
        refused(appointments.callNext(desk.auth(), karim), 409, "APPOINTMENT_NONE_WAITING");
        assertThat(appointments.read(appointments.day(desk.auth(), karim.userId(), today), 200).has("next")).isFalse();
        // Nobody is next on another day's list.
        appointments.backdate(first, today.minusDays(1));
        assertThat(appointments.read(appointments.day(mona.auth(), mona.userId(), today.minusDays(1)), 200).has("next")).isFalse();
    }

    @Test
    void twoPressNextAtOnce_onePatientIsCalled() throws Exception {
        appointments.arrived(desk.auth(), mona, ahmed);
        appointments.arrived(desk.auth(), mona, sara);
        assertThat(atOnce(() -> appointments.callNext(mona.auth(), mona), () -> appointments.callNext(nurse.auth(), mona)))
                .containsExactlyInAnyOrder(200, 409);
        assertThat(inside()).isEqualTo(1);
        refused(appointments.callNext(nurse.auth(), mona), 409, "APPOINTMENT_DOCTOR_BUSY");
    }

    @Test
    void oneInside_howeverTheyAreCalled() throws Exception {
        long one = appointments.arrived(desk.auth(), mona, ahmed);
        long two = appointments.arrived(desk.auth(), mona, sara);
        assertThat(atOnce(() -> appointments.step(mona.auth(), one, "WAITING", "WITH_DOCTOR"),
                () -> appointments.step(nurse.auth(), two, "WAITING", "WITH_DOCTOR"))).containsExactlyInAnyOrder(200, 409);
        assertThat(inside()).isEqualTo(1);
        long in = appointments.status(one).equals("WITH_DOCTOR") ? one : two;
        long out = in == one ? two : one;
        refused(appointments.step(desk.auth(), out, "WAITING", "WITH_DOCTOR"), 409, "APPOINTMENT_DOCTOR_BUSY");
        appointments.step(desk.auth(), in, "WITH_DOCTOR", "DONE").andExpect(status().isOk());
        appointments.callNext(desk.auth(), mona).andExpect(status().isOk());
        refused(appointments.step(desk.auth(), in, "DONE", "WITH_DOCTOR"), 409, "APPOINTMENT_DOCTOR_BUSY");
        // Another doctor's room is another room.
        appointments.arrived(desk.auth(), karim, omar);
        appointments.callNext(desk.auth(), karim).andExpect(status().isOk());
    }

    /** Neither line is the other's, so only the lock on the doctor's day keeps them apart. */
    @Test
    void takingBackDone_whileNextIsPressed_stillOneInside() throws Exception {
        long done = appointments.arrived(desk.auth(), mona, ahmed);
        appointments.arrived(desk.auth(), mona, sara);
        appointments.callNext(desk.auth(), mona).andExpect(status().isOk());
        for (int round = 0; round < 15; round++) {
            appointments.step(desk.auth(), done, "WITH_DOCTOR", "DONE").andExpect(status().isOk());
            int seen = appointments.version(done);
            assertThat(atOnce(() -> appointments.stepSeen(desk.auth(), done, seen, "WITH_DOCTOR"),
                    () -> appointments.callNext(mona.auth(), mona))).as("round " + round).containsExactlyInAnyOrder(200, 409);
            assertThat(inside()).isEqualTo(1);
            if (appointments.status(done).equals("DONE")) {
                long in = jdbc.queryForObject("SELECT id FROM appointment WHERE facility_id = ? AND status = 'WITH_DOCTOR'",
                        Long.class, clinic);
                appointments.step(desk.auth(), in, "WITH_DOCTOR", "WAITING").andExpect(status().isOk());
                appointments.step(desk.auth(), done, "DONE", "WITH_DOCTOR").andExpect(status().isOk());
            }
        }
    }

    /** Review Focus 1: called, and nobody came in. */
    @Test
    void whoeverWasSentBack_comesAfterTheOthers() throws Exception {
        long one = appointments.arrived(desk.auth(), mona, ahmed);
        long two = appointments.arrived(desk.auth(), mona, sara);
        String since = row(one).path("arrived_at").asString();
        appointments.callNext(mona.auth(), mona).andExpect(jsonPath("$.id").value(one));
        appointments.step(mona.auth(), one, "WITH_DOCTOR", "WAITING").andExpect(status().isOk())
                .andExpect(jsonPath("$.called_at").doesNotExist());
        assertThat(row(one).path("arrived_at").asString()).isEqualTo(since);
        assertThat(next()).isEqualTo(two);
        appointments.callNext(mona.auth(), mona).andExpect(jsonPath("$.id").value(two));
        assertThat(next()).isEqualTo(one);
        appointments.step(mona.auth(), two, "WITH_DOCTOR", "WAITING").andExpect(status().isOk());
        // Both were called: whoever was sent back first.
        appointments.callNext(mona.auth(), mona).andExpect(jsonPath("$.id").value(one));
    }

    // --- leaving and the licence (QUE-1, QUE-8) ------------------------------------------------------

    @Test
    void whoeverLeft_isToldApartFromWhoeverCancelled() throws Exception {
        long id = appointments.arrived(desk.auth(), mona, ahmed);
        appointments.callNext(mona.auth(), mona).andExpect(status().isOk());
        appointments.step(mona.auth(), id, "WITH_DOCTOR", "CANCELLED").andExpect(status().isOk())
                .andExpect(jsonPath("$.arrived_at").isNotEmpty()).andExpect(jsonPath("$.ended_at").isNotEmpty());
        long cancelled = appointments.booked(desk.auth(), ofFile(mona, today, sara));
        appointments.step(mona.auth(), cancelled, "BOOKED", "CANCELLED").andExpect(status().isOk())
                .andExpect(jsonPath("$.arrived_at").doesNotExist()).andExpect(jsonPath("$.ended_at").isNotEmpty());
    }

    /** Review Focus 4. */
    @Test
    void aLicenceWithdrawnDuringTheDay_stopsArrivalsAndCalls_butNothingIsStuck() throws Exception {
        long in = appointments.arrived(desk.auth(), mona, ahmed);
        long waiting = appointments.arrived(desk.auth(), mona, sara);
        appointments.callNext(mona.auth(), mona).andExpect(status().isOk());
        withdrawLicence();

        appointments.step(desk.auth(), in, "WITH_DOCTOR", "CANCELLED").andExpect(status().isOk());
        refused(appointments.callNext(desk.auth(), mona), 409, "APPOINTMENT_DOCTOR_UNVERIFIED");
        refused(appointments.step(desk.auth(), waiting, "WAITING", "WITH_DOCTOR"), 409, "APPOINTMENT_DOCTOR_UNVERIFIED");
        refused(appointments.walkIn(desk.auth(), mona, omar), 409, "APPOINTMENT_DOCTOR_UNVERIFIED");
        long omars = appointments.booked(desk.auth(), ofFile(mona, today, omar));
        refused(appointments.step(desk.auth(), omars, "BOOKED", "WAITING"), 409, "APPOINTMENT_DOCTOR_UNVERIFIED");
        // Whoever waits can go to another doctor, and nobody can be sent here to wait.
        appointments.move(desk.auth(), waiting, "WAITING", karim, today, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING"));
        refused(appointments.move(desk.auth(), waiting, "WAITING", mona, today, null), 409, "APPOINTMENT_DOCTOR_UNVERIFIED");
        appointments.step(desk.auth(), omars, "BOOKED", "CANCELLED").andExpect(status().isOk());
    }

    /** The other half of QUE-8. */
    @Test
    void aDoctorWhoLeft_callsNobody_butNothingIsStuck() throws Exception {
        long id = appointments.arrived(desk.auth(), mona, ahmed);
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'left' WHERE id = ?", mona.grantId());
        refused(appointments.step(desk.auth(), id, "WAITING", "WITH_DOCTOR"), 404, "APPOINTMENT_DOCTOR_NOT_FOUND");
        refused(appointments.callNext(desk.auth(), mona), 404, "APPOINTMENT_DOCTOR_NOT_FOUND");
        refused(appointments.walkIn(desk.auth(), mona, sara), 404, "APPOINTMENT_DOCTOR_NOT_FOUND");
        appointments.move(desk.auth(), id, "WAITING", karim, today, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING"));
    }

    // --- what is kept (QUE-2, QUE-7, QUE-10) ---------------------------------------------------------

    @Test
    void everyStep_keepsWhoAndWhere() throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        appointments.move(desk.auth(), id, "BOOKED", karim, today, null).andExpect(status().isOk());
        appointments.step(nurse.auth(), id, "BOOKED", "WAITING").andExpect(status().isOk());
        appointments.callNext(karim.auth(), karim).andExpect(status().isOk());
        long visit = visits.record(karim.auth(), ahmed, "Flu");

        List<Map<String, Object>> events = appointments.events(id);
        assertThat(events).extracting(e -> e.get("step"))
                .containsExactly(">BOOKED", "BOOKED>BOOKED", "BOOKED>WAITING", "WAITING>WITH_DOCTOR", "WITH_DOCTOR>DONE");
        assertThat(events).extracting(e -> e.get("by_user")).containsExactly(desk.userId(), desk.userId(), nurse.userId(),
                karim.userId(), karim.userId());
        assertThat(events).extracting(e -> e.get("doctor_id")).containsExactly(mona.userId(), karim.userId(), karim.userId(),
                karim.userId(), karim.userId());
        assertThat(events).extracting(e -> e.get("visit_id")).containsExactly(null, null, null, null, visit);
    }

    @Test
    void aRefusedStepOrVisit_isNotKept() throws Exception {
        long id = appointments.arrived(desk.auth(), mona, ahmed);
        appointments.callNext(mona.auth(), mona).andExpect(status().isOk());
        List<String> before = appointments.steps(id);
        refused(appointments.step(desk.auth(), id, "WITH_DOCTOR", "NO_SHOW"), 400, "APPOINTMENT_STEP_INVALID");
        visits.post(mona.auth(), "/api/v1/patients/" + ahmed + "/visits", Map.of()).andExpect(status().isBadRequest());
        assertThat(appointments.status(id)).isEqualTo("WITH_DOCTOR");
        assertThat(appointments.steps(id)).isEqualTo(before);
    }

    @Test
    void aCorrection_yesterdaysVisit_andAnotherDoctors_leaveTheTurn() throws Exception {
        long earlier = visits.record(mona.auth(), ahmed, "Cough");
        long id = appointments.arrived(desk.auth(), mona, ahmed);
        appointments.callNext(mona.auth(), mona).andExpect(status().isOk());
        visits.post(mona.auth(), "/api/v1/visits/" + earlier + "/amend",
                Map.of("diagnosis", "Cold", "amendment_reason", "Wrong word")).andExpect(status().is2xxSuccessful());
        visits.post(mona.auth(), "/api/v1/patients/" + ahmed + "/visits", Map.of("diagnosis", "Flu", "visit_datetime",
                ClinicDay.startOf(today).minusHours(4).toString())).andExpect(status().isCreated());
        visits.record(karim.auth(), ahmed, "Rash");
        assertThat(appointments.status(id)).isEqualTo("WITH_DOCTOR");
        visits.record(mona.auth(), ahmed, "Flu");
        assertThat(appointments.status(id)).isEqualTo("DONE");
    }

    /** Review Focus 2 and 5: only the doctor learns it, and only until they write the visit. */
    @Test
    void withoutAVisit_isForTheDoctor_untilTheyWriteIt() throws Exception {
        long id = appointments.arrived(desk.auth(), mona, ahmed);
        appointments.callNext(desk.auth(), mona).andExpect(status().isOk());
        appointments.step(desk.auth(), id, "WITH_DOCTOR", "DONE").andExpect(status().isOk())
                .andExpect(jsonPath("$.without_visit").doesNotExist());
        staff.grant(karim, StaffType.NURSE, "ACTIVE");
        for (Member other : List.of(desk, nurse, karim)) {
            assertThat(appointments.list(other.auth(), mona, today).getFirst().has("without_visit")).isFalse();
        }
        assertThat(row(id).path("without_visit").asBoolean()).isTrue();

        String ended = row(id).path("ended_at").asString();
        int version = appointments.version(id);
        long visit = visits.record(mona.auth(), ahmed, "Repeat prescription");
        assertThat(row(id).path("without_visit").isBoolean()).isTrue();
        assertThat(row(id).path("without_visit").asBoolean()).isFalse();
        assertThat(row(id).path("ended_at").asString()).isEqualTo(ended);
        assertThat(appointments.events(id).getLast()).containsEntry("step", "DONE>DONE").containsEntry("visit_id", visit);
        assertThat(appointments.version(id)).isEqualTo(version);
        // A second visit on the same day changes nothing.
        visits.record(mona.auth(), ahmed, "Flu");
        assertThat(appointments.events(id).getLast()).containsEntry("visit_id", visit);
    }

    /** Nobody but the doctor can tell from the times that a visit closed the turn. */
    @Test
    void aTurnClosedByAVisit_looksLikeAnyOtherToReception() throws Exception {
        appointments.arrived(desk.auth(), mona, ahmed);
        visits.record(mona.auth(), ahmed, "Flu");
        long pressed = appointments.arrived(desk.auth(), mona, sara);
        appointments.callNext(desk.auth(), mona).andExpect(status().isOk()).andExpect(jsonPath("$.called_at").isNotEmpty());
        appointments.step(desk.auth(), pressed, "WITH_DOCTOR", "DONE").andExpect(status().isOk());
        List<JsonNode> seen = appointments.list(desk.auth(), mona, today);
        assertThat(seen).hasSize(2).allMatch(row -> row.has("arrived_at") && row.has("ended_at") && !row.has("called_at"));
        assertThat(row(pressed).has("called_at")).isTrue();
    }

    /** Done without a visit, then the patient came back; the doctor now writes the first one up. */
    @Test
    void aLateVisit_isTheFinishedTurns_notTheWaitingPatients() throws Exception {
        long first = appointments.arrived(desk.auth(), mona, ahmed);
        appointments.callNext(desk.auth(), mona).andExpect(status().isOk());
        appointments.step(desk.auth(), first, "WITH_DOCTOR", "DONE").andExpect(status().isOk());
        long again = appointments.arrived(desk.auth(), mona, ahmed);
        visits.record(mona.auth(), ahmed, "Flu");
        assertThat(appointments.status(again)).isEqualTo("WAITING");
        assertThat(row(first).path("without_visit").asBoolean()).isFalse();
        // The next one is for whoever waits, and someone who is with the doctor always comes first.
        visits.record(mona.auth(), ahmed, "Cough");
        assertThat(appointments.status(again)).isEqualTo("DONE");
    }

    /** Review Focus 3: the version before this one wrote rows and no events. */
    @Test
    void rowsWithoutEvents_stillWork() throws Exception {
        long id = jdbc.queryForObject("INSERT INTO appointment (facility_id, doctor_id, day, number, patient_id, status, "
                + "booked_by, updated_by) VALUES (?, ?, ?, 1, ?, 'WAITING', ?, ?) RETURNING id", Long.class, clinic, mona.userId(),
                today, ahmed, desk.userId(), desk.userId());
        assertThat(row(id).has("arrived_at")).isFalse();
        assertThat(next()).isEqualTo(id);
        appointments.callNext(mona.auth(), mona).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.called_at").isNotEmpty());
        jdbc.update("UPDATE appointment SET status = 'DONE' WHERE id = ?", id);
        assertThat(row(id).has("without_visit")).isFalse();
        assertThat(row(id).has("called_at")).isFalse();
        visits.record(mona.auth(), ahmed, "Flu");
        assertThat(appointments.status(id)).isEqualTo("DONE");
    }

    // --- the access log (Q2) -------------------------------------------------------------------------

    @Test
    void twoReadsAtOnce_writeOneLine() throws Exception {
        for (int round = 0; round < 12; round++) {
            long patient = patients.insert(clinic, 3000 + round, "Patient " + round, "010012" + (20000 + round), "F");
            appointments.arrived(desk.auth(), mona, patient);
            atOnce(() -> appointments.day(nurse.auth(), mona.userId(), today),
                    () -> appointments.day(nurse.auth(), mona.userId(), today));
            assertThat(appointments.logged(patient)).as("round " + round).containsExactly("CHANGE_APPOINTMENT",
                    "SEARCH_RESULT_SHOWN");
        }
    }

    // ------------------------------------------------------------------

    private ResultActions swap(long id, long patient) throws Exception {
        return appointments.post(desk.auth(), AppointmentFixtures.PATH + "/" + id + "/status",
                Map.of("version", appointments.version(id), "to", "WAITING", "patient_id", patient));
    }

    private void withdrawLicence() {
        jdbc.update("UPDATE doctor_licence SET state = 'WITHDRAWN', decided_at = now(), reason = 'Struck off' "
                + "WHERE app_user_id = ?", mona.userId());
    }

    /** Whom the doctor's page names as next. */
    private long next() throws Exception {
        return appointments.read(appointments.day(mona.auth(), mona.userId(), today), 200).path("next").asLong();
    }

    /** One line of Dr. Mona's list, as she reads it. */
    private JsonNode row(long id) throws Exception {
        return appointments.list(mona.auth(), mona, today).stream().filter(row -> row.path("id").asLong() == id)
                .findFirst().orElseThrow();
    }

    private int inside() {
        return jdbc.queryForObject("SELECT count(*) FROM appointment WHERE facility_id = ? AND status = 'WITH_DOCTOR'",
                Integer.class, clinic);
    }

    private static void refused(ResultActions answer, int status, String code) throws Exception {
        answer.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }
}
