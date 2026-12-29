package com.carepath.web;

import static com.carepath.support.AppointmentFixtures.ofFile;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.OffsetDateTime;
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
import com.carepath.support.VisitFixtures;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** APT-7: recording a visit takes the patient off the doctor's list. */
@AutoConfigureMockMvc
class AppointmentVisitIT extends IntegrationTest {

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
    private VisitFixtures visits;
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
        visits = new VisitFixtures(mockMvc, mapper);
        clinic = staff.verifiedClinic();
        mona = staff.active(clinic, StaffType.DOCTOR);
        karim = staff.active(clinic, StaffType.DOCTOR);
        desk = staff.active(clinic, StaffType.RECEPTIONIST);
        ahmed = patients.insert(clinic, 901, "Ahmed Ali", "01001234567", "M");
        today = clinicDay.today();
    }

    @ParameterizedTest
    @ValueSource(strings = {"BOOKED", "WAITING", "WITH_DOCTOR"})
    void anOpenAppointment_isDone(String state) throws Exception {
        long id = booked(mona, state);
        int seen = appointments.version(id);
        visits.record(mona.auth(), ahmed, "Flu");
        assertThat(appointments.status(id)).isEqualTo("DONE");
        // A screen that still shows them as they were is told.
        appointments.stepSeen(desk.auth(), id, seen, "CANCELLED").andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT updated_by FROM appointment WHERE id = ?", Long.class, id))
                .isEqualTo(mona.userId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCELLED", "NO_SHOW"})
    void whatIsOver_staysAsItWas(String state) throws Exception {
        long id = booked(mona, state);
        visits.record(mona.auth(), ahmed, "Flu");
        assertThat(appointments.status(id)).isEqualTo(state);
    }

    @Test
    void anotherDoctors_anotherDays_andAnotherPatients_stayOpen() throws Exception {
        long karims = booked(karim, "WAITING");
        long tomorrows = appointments.booked(desk.auth(), ofFile(mona, today.plusDays(1), ahmed));
        long saras = appointments.booked(desk.auth(),
                ofFile(mona, today, patients.insert(clinic, 902, "Sara Hassan", "01001234568", "F")));
        visits.record(mona.auth(), ahmed, "Flu");
        assertThat(appointments.status(karims)).isEqualTo("WAITING");
        assertThat(appointments.status(tomorrows)).isEqualTo("BOOKED");
        assertThat(appointments.status(saras)).isEqualTo("BOOKED");
    }

    /** Written up the next morning: it closes the evening it belongs to (Review Focus 3). */
    @Test
    void aVisitDatedYesterday_closesYesterdays() throws Exception {
        long yesterdays = booked(mona, "WITH_DOCTOR");
        appointments.backdate(yesterdays, today.minusDays(1));
        long todays = appointments.booked(desk.auth(), ofFile(mona, today, ahmed));
        OffsetDateTime afterMidnight = ClinicDay.startOf(today).minusHours(4);
        visits.post(mona.auth(), "/api/v1/patients/" + ahmed + "/visits",
                Map.of("diagnosis", "Flu", "visit_datetime", afterMidnight.toString())).andExpect(status().isCreated());
        assertThat(appointments.status(yesterdays)).isEqualTo("DONE");
        assertThat(appointments.status(todays)).isEqualTo("BOOKED");
    }

    /** The visit goes into the patient's own file; the booking was made for the emergency one. */
    @Test
    void aLinkedFilesAppointment_isThePatients() throws Exception {
        long emergency = patients.openWithoutId(mona.auth(), Map.of("description", "Blue shirt"));
        long id = appointments.booked(desk.auth(), ofFile(mona, today, emergency));
        long main = patients.register(desk.auth(), PatientFixtures.nationalId(1980), "Mona Ali", "01001234560");
        appointments.post(mona.auth(), "/api/v1/patients/" + emergency + "/link", Map.of("main_patient_id", main))
                .andExpect(status().isOk());
        visits.record(mona.auth(), main, "Flu");
        assertThat(appointments.status(id)).isEqualTo("DONE");
    }

    @Test
    void aVisitThatIsRefused_closesNothing() throws Exception {
        long id = booked(mona, "WITH_DOCTOR");
        visits.post(mona.auth(), "/api/v1/patients/" + ahmed + "/visits", Map.of()).andExpect(status().isBadRequest());
        assertThat(appointments.status(id)).isEqualTo("WITH_DOCTOR");
    }

    private long booked(Member doctor, String state) throws Exception {
        long id = appointments.booked(desk.auth(), ofFile(doctor, today, ahmed));
        jdbc.update("UPDATE appointment SET status = ? WHERE id = ?", state, id);
        return id;
    }
}
