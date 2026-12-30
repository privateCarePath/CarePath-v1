package com.carepath.appointment;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.carepath.audit.AccessLogWriter;
import com.carepath.audit.AuditAction;
import com.carepath.domain.AppUser;
import com.carepath.domain.StaffRole;
import com.carepath.domain.StaffType;
import com.carepath.licence.DoctorGate;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.patient.PatientFileNumbers;
import com.carepath.patient.PatientFiles;
import com.carepath.patient.Patient;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.AppointmentEventRepository;
import com.carepath.repository.AppointmentRepository;
import com.carepath.repository.PatientRepository;
import com.carepath.repository.StaffRoleRepository;
import com.carepath.service.CurrentStaff;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.ListCap;
import com.carepath.service.StaffGrants;
import com.carepath.web.dto.AppointmentDayResponse;
import com.carepath.web.dto.AppointmentDoctorResponse;
import com.carepath.web.dto.AppointmentResponse;
import com.carepath.web.dto.AppointmentStatusRequest;
import com.carepath.web.dto.ArrivalRequest;
import com.carepath.web.dto.BookAppointmentRequest;
import com.carepath.web.dto.CallNextRequest;
import com.carepath.web.dto.MoveAppointmentRequest;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The bound clinic's appointments (designs 2026-12-29): booking, the day's list, arrivals, "Next", the other steps
 * and moving. Every one of them is kept as an {@link AppointmentEvent} in its own transaction.
 *
 * <p>Two changes of one appointment wait on its row. The caller names the version they saw, so the second of two is
 * told (APT-6). What a row alone can't say is kept by two more locks: the clinic's file numbers, which linking two
 * files takes too, for one place at a time for a patient (QUE-3), and the list's counter ({@link AppointmentNumbers})
 * for its numbers and for one patient with a doctor (QUE-6). They are taken in this order: files, list, appointment.
 */
@Service
public class AppointmentService {

    /** Numbers a doctor's day can have. It keeps the list readable in one answer. */
    static final int MAX_NUMBER = 200;
    /** Before any clinic used CarePath. */
    private static final LocalDate FIRST_DAY = LocalDate.of(2020, 1, 1);

    private final AppointmentRepository appointments;
    private final AppointmentEventRepository events;
    private final AppointmentNumbers numbers;
    private final PatientFileNumbers fileNumbers;
    private final DoctorGate gate;
    private final PatientRepository patients;
    private final PatientFiles files;
    private final AppUserRepository users;
    private final StaffRoleRepository roles;
    private final StaffGrants grants;
    private final ArabicNameNormalizer spelling;
    private final AppointmentViews views;
    private final AccessLogWriter accessLog;
    private final ClinicDay clinicDay;

    AppointmentService(AppointmentRepository appointments, AppointmentEventRepository events, AppointmentNumbers numbers,
                       PatientFileNumbers fileNumbers, DoctorGate gate, PatientRepository patients,
                       PatientFiles files, AppUserRepository users, StaffRoleRepository roles, StaffGrants grants,
                       ArabicNameNormalizer spelling, AppointmentViews views, AccessLogWriter accessLog,
                       ClinicDay clinicDay) {
        this.appointments = appointments;
        this.events = events;
        this.numbers = numbers;
        this.fileNumbers = fileNumbers;
        this.gate = gate;
        this.patients = patients;
        this.files = files;
        this.users = users;
        this.roles = roles;
        this.grants = grants;
        this.spelling = spelling;
        this.views = views;
        this.accessLog = accessLog;
        this.clinicDay = clinicDay;
    }

    /** The doctors whose lists the caller may open, by name; after them those who left with patients on theirs (APT-11). */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @Transactional(readOnly = true)
    public List<AppointmentDoctorResponse> doctors() {
        Reach reach = reach();
        List<StaffRole> active = ListCap.enforce("doctors", roles.findActiveDoctors(CurrentStaff.clinicId(), ListCap.limit()))
                .stream().filter(role -> reach.includes(role.getAppUserId())).toList();
        List<Long> here = active.stream().map(StaffRole::getAppUserId).toList();
        List<Long> left = appointments.findDoctorsWith(clinicDay.today(), AppointmentStatus.OPEN).stream()
                .filter(id -> reach.includes(id) && !here.contains(id)).sorted().toList();
        List<Long> all = new ArrayList<>(here);
        all.addAll(left);
        Map<Long, AppUser> byId = users.findAllById(all).stream()
                .collect(Collectors.toMap(AppUser::getId, Function.identity()));
        List<AppointmentDoctorResponse> answer = new ArrayList<>();
        active.forEach(role -> answer.add(new AppointmentDoctorResponse(role.getAppUserId(),
                byId.get(role.getAppUserId()).getFullName(), role.getSpecialty(), true)));
        left.forEach(id -> answer.add(new AppointmentDoctorResponse(id, byId.get(id).getFullName(), null, false)));
        return answer;
    }

    /** One doctor's day. The page reads it again and again, so the log takes each patient once a day (APT-12). */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @Transactional
    public AppointmentDayResponse day(long doctorId, LocalDate asked) {
        Reach reach = reach();
        LocalDate today = clinicDay.today();
        LocalDate day = asked == null ? today : asked;
        if (day.isBefore(FIRST_DAY) || day.isAfter(lastDay(today))) {
            throw new DomainException(DomainError.APPOINTMENT_DAY_INVALID);
        }
        // A doctor who left still has a list to look back on and to move patients from.
        if (!reach.includes(doctorId) || !(isActiveDoctor(doctorId) || appointments.existsByDoctorId(doctorId))) {
            throw new DomainException(DomainError.APPOINTMENT_DOCTOR_NOT_FOUND);
        }
        List<Appointment> found = appointments.findByDoctorIdAndDayOrderByNumberAsc(doctorId, day);
        Map<Long, AppointmentHistory> histories = views.histories(found);
        List<AppointmentResponse> rows = views.of(found, histories, isOwn(doctorId));
        Long next = !day.equals(today) ? null
                : AppointmentHistory.next(found, histories).map(Appointment::getId).orElse(null);
        accessLog.recordStaffAccessOnceSince(ClinicDay.startOf(today), AuditAction.SEARCH_RESULT_SHOWN,
                rows.stream().map(AppointmentResponse::patientId).filter(Objects::nonNull).toList());
        return new AppointmentDayResponse(day, today, next, rows);
    }

    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @Transactional
    public AppointmentResponse book(BookAppointmentRequest request) {
        requireBookable(reach(), request.doctorId(), request.day());
        long by = CurrentStaff.caller().userId();
        Appointment booking = request.patientId() == null
                ? Appointment.forName(request.fullName(), request.phone(), request.note(), by)
                : Appointment.forFile(requireFile(request.patientId()).getId(), request.note(), by);
        enter(booking, request.doctorId(), request.day());
        booking.at(request.time());
        return saved(booking, null);
    }

    /** A patient who is here now (QUE-4): their booking for today if they have one, or a new line at the end. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @Transactional
    public AppointmentResponse arrive(ArrivalRequest request) {
        long doctorId = request.doctorId();
        LocalDate today = clinicDay.today();
        requireBookable(reach(), doctorId, today);
        fileNumbers.lock(CurrentStaff.clinicId());
        numbers.hold(CurrentStaff.clinicId(), doctorId, today);
        Patient file = requireFile(request.patientId());
        requireVerified(doctorId);
        requireNowhereElse(null, file.getId(), doctorId, today);
        long by = CurrentStaff.caller().userId();
        Optional<Appointment> booked = appointments.lockOfPatient(doctorId, today, filesOf(file.getId()),
                Set.of(AppointmentStatus.BOOKED)).stream().findFirst();
        Appointment arrival = booked.orElseGet(() -> Appointment.forFile(file.getId(), null, by));
        AppointmentStatus from = booked.map(Appointment::getStatus).orElse(null);
        if (from == null) {
            enter(arrival, doctorId, today);
        }
        arrival.become(AppointmentStatus.WAITING, by);
        return saved(arrival, from);
    }

    /** The next patient goes in, the same one whoever presses it (QUE-5, QUE-6). */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @Transactional
    public AppointmentResponse callNext(CallNextRequest request) {
        long doctorId = request.doctorId();
        LocalDate today = clinicDay.today();
        requireBookable(reach(), doctorId, today);
        requireVerified(doctorId);
        numbers.hold(CurrentStaff.clinicId(), doctorId, today);
        List<Appointment> here = appointments.lockOfDay(doctorId, today, AppointmentStatus.HERE);
        if (here.stream().anyMatch(row -> row.getStatus() == AppointmentStatus.WITH_DOCTOR)) {
            throw new DomainException(DomainError.APPOINTMENT_DOCTOR_BUSY);
        }
        Appointment next = AppointmentHistory.next(here, views.histories(here))
                .orElseThrow(() -> new DomainException(DomainError.APPOINTMENT_NONE_WAITING));
        next.become(AppointmentStatus.WITH_DOCTOR, CurrentStaff.caller().userId());
        return saved(next, AppointmentStatus.WAITING);
    }

    /**
     * Takes the next step, or a step back (APT-5, APT-6). Someone who waits and is told to wait with another file had
     * the wrong one: only the file changes, so whatever is refused, they stay on the list.
     */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @Transactional
    public AppointmentResponse step(long id, AppointmentStatusRequest request) {
        Reach reach = reach();
        AppointmentStatus to = request.to();
        holdFor(id, to);
        Appointment appointment = lock(reach, id, request.version());
        AppointmentStatus from = appointment.getStatus();
        boolean swapsFile = from == AppointmentStatus.WAITING && to == from && request.patientId() != null;
        boolean arrives = to == AppointmentStatus.WAITING && from != AppointmentStatus.WITH_DOCTOR;
        if (!(from.canBecome(to) || swapsFile) || (request.patientId() != null && !arrives)) {
            throw new DomainException(DomainError.APPOINTMENT_STEP_INVALID);
        }
        LocalDate today = clinicDay.today();
        if ((arrives && !appointment.getDay().equals(today))
                || (from == AppointmentStatus.DONE && !appointment.getDay().equals(today))
                || (to == AppointmentStatus.NO_SHOW && appointment.getDay().isAfter(today))) {
            throw new DomainException(DomainError.APPOINTMENT_NOT_TODAY);
        }
        // Someone without a file gets one on arrival, and a file chosen by mistake is put right the same way.
        Long before = appointment.getPatientId();
        boolean newFile = request.patientId() != null && !request.patientId().equals(before);
        if (arrives && before == null && !newFile) {
            throw new DomainException(DomainError.APPOINTMENT_NEEDS_FILE);
        }
        // The check comes before any change to the row: its query would write the change out first.
        Long file = newFile ? requireFile(request.patientId()).getId() : before;
        if (to.isOpen() && (newFile || !from.isOpen())) {
            requireOnlyOne(appointment, file, appointment.getDoctorId(), appointment.getDay());
        }
        requireRoomFor(appointment, file, from, to);
        if (newFile) {
            appointment.nameFile(file);
            if (before != null) {
                // It leaves that file's appointments, so its log says so too (APT-12).
                accessLog.recordStaffAccess(AuditAction.CHANGE_APPOINTMENT, List.of(before));
            }
        }
        appointment.become(to, CurrentStaff.caller().userId());
        return saved(appointment, from);
    }

    /** To another day, doctor or time (APT-8). */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @Transactional
    public AppointmentResponse move(long id, MoveAppointmentRequest request) {
        Reach reach = reach();
        // The list it goes to comes before its row, as in every other change.
        numbers.hold(CurrentStaff.clinicId(), request.doctorId(), request.day());
        Appointment appointment = lock(reach, id, request.version());
        AppointmentStatus from = appointment.getStatus();
        if (from != AppointmentStatus.BOOKED && from != AppointmentStatus.WAITING && from != AppointmentStatus.NO_SHOW) {
            throw new DomainException(DomainError.APPOINTMENT_STEP_INVALID);
        }
        requireBookable(reach, request.doctorId(), request.day());
        boolean sameDay = appointment.getDay().equals(request.day());
        boolean stillWaits = from == AppointmentStatus.WAITING && sameDay;
        if (stillWaits && !appointment.getDoctorId().equals(request.doctorId())) {
            // They arrive at the other doctor's.
            requireVerified(request.doctorId());
        }
        if (!sameDay || !appointment.getDoctorId().equals(request.doctorId())) {
            enter(appointment, request.doctorId(), request.day());
        } else if (!from.isOpen()) {
            requireOnlyOne(appointment, appointment.getPatientId(), request.doctorId(), request.day());
        }
        appointment.at(request.time());
        appointment.become(stillWaits ? from : AppointmentStatus.BOOKED, CurrentStaff.caller().userId());
        return saved(appointment, from);
    }

    // ------------------------------------------------------------------

    /** Whose lists the caller may work with: everyone's, or only their own as a doctor (APT-1). */
    private record Reach(Long onlyDoctor) {

        boolean includes(long doctorId) {
            return onlyDoctor == null || onlyDoctor == doctorId;
        }
    }

    /** From the grants as they are now: the token's roles outlive one that was taken away. */
    private Reach reach() {
        if (grants.active(StaffType.RECEPTIONIST, StaffType.NURSE).isPresent()) {
            return new Reach(null);
        }
        if (grants.active(StaffType.DOCTOR).isPresent()) {
            return new Reach(CurrentStaff.caller().userId());
        }
        throw new DomainException(DomainError.DESK_GRANT_REQUIRED);
    }

    /** Whether it is the caller's own list as a doctor here. */
    private boolean isOwn(long doctorId) {
        return CurrentStaff.caller().userId() == doctorId && grants.active(StaffType.DOCTOR).isPresent();
    }

    /** The locks of a step to here, before its row's: where the patient's files are, and who is with the doctor. */
    private void holdFor(long id, AppointmentStatus to) {
        long clinic = CurrentStaff.clinicId();
        if (AppointmentStatus.HERE.contains(to)) {
            fileNumbers.lock(clinic);
        }
        if (to == AppointmentStatus.WITH_DOCTOR) {
            appointments.findPlace(id).ifPresent(place -> numbers.hold(clinic, place.getDoctorId(), place.getDay()));
        }
    }

    /** What an arrival and a call need: one place for the patient, one patient for the doctor, a checked licence. */
    private void requireRoomFor(Appointment appointment, Long file, AppointmentStatus from, AppointmentStatus to) {
        if (!AppointmentStatus.HERE.contains(to) || from == AppointmentStatus.WITH_DOCTOR) {
            return;
        }
        if (to == AppointmentStatus.WAITING || from == AppointmentStatus.DONE) {
            requireNowhereElse(appointment.getId(), file, appointment.getDoctorId(), appointment.getDay());
        }
        // Taking back "Done" is neither an arrival nor a call, and nor is changing the file of someone who waits.
        if (from != AppointmentStatus.DONE && from != to) {
            if (!isActiveDoctor(appointment.getDoctorId())) {
                throw new DomainException(DomainError.APPOINTMENT_DOCTOR_NOT_FOUND);
            }
            requireVerified(appointment.getDoctorId());
        }
        if (to == AppointmentStatus.WITH_DOCTOR && appointments.existsByDoctorIdAndDayAndStatus(appointment.getDoctorId(),
                appointment.getDay(), AppointmentStatus.WITH_DOCTOR)) {
            throw new DomainException(DomainError.APPOINTMENT_DOCTOR_BUSY);
        }
    }

    /** QUE-8, as it is at this moment. */
    private void requireVerified(long doctorId) {
        if (!gate.isVerified(doctorId)) {
            throw new DomainException(DomainError.APPOINTMENT_DOCTOR_UNVERIFIED);
        }
    }

    /** QUE-3: whichever of their files it is, a patient waits for or is with one doctor at a time, once. */
    private void requireNowhereElse(Long except, long file, long doctorId, LocalDate day) {
        appointments.findByDayAndPatientIdInAndStatusIn(day, filesOf(file), AppointmentStatus.HERE).stream()
                .filter(row -> !row.getId().equals(except)).findFirst().ifPresent(row -> {
                    throw new DomainException(row.getDoctorId() == doctorId ? DomainError.APPOINTMENT_EXISTS
                            : DomainError.APPOINTMENT_ELSEWHERE);
                });
    }

    private List<Long> filesOf(long file) {
        return patients.findById(file).map(patient -> files.together(patient).stream().map(Patient::getId).toList())
                .orElseThrow();
    }

    /** The appointment, once nobody else can change it, as the caller saw it. */
    private Appointment lock(Reach reach, long id, int seen) {
        CurrentStaff.clinicId();
        Appointment appointment = appointments.lockById(id).filter(row -> reach.includes(row.getDoctorId()))
                .orElseThrow(() -> new DomainException(DomainError.APPOINTMENT_NOT_FOUND));
        if (appointment.getVersion() != seen) {
            throw new DomainException(DomainError.APPOINTMENT_CHANGED);
        }
        return appointment;
    }

    private void requireBookable(Reach reach, long doctorId, LocalDate day) {
        if (!reach.includes(doctorId) || !isActiveDoctor(doctorId)) {
            throw new DomainException(DomainError.APPOINTMENT_DOCTOR_NOT_FOUND);
        }
        LocalDate today = clinicDay.today();
        if (day.isBefore(today) || day.isAfter(lastDay(today))) {
            throw new DomainException(DomainError.APPOINTMENT_DAY_INVALID);
        }
    }

    private boolean isActiveDoctor(long userId) {
        return roles.isActiveDoctor(CurrentStaff.clinicId(), userId);
    }

    private static LocalDate lastDay(LocalDate today) {
        return today.plusYears(1);
    }

    /** A file of this clinic that isn't linked to another: that other one is the patient's. */
    private Patient requireFile(long patientId) {
        Patient file = patients.findById(patientId)
                .orElseThrow(() -> new DomainException(DomainError.PATIENT_NOT_FOUND));
        if (file.getMainPatientId() != null) {
            throw new DomainException(DomainError.PATIENT_FILE_LINKED);
        }
        return file;
    }

    /** Puts it at the end of a doctor's day. The number comes first: its lock makes the check hold. */
    private void enter(Appointment appointment, long doctorId, LocalDate day) {
        int number = numbers.next(CurrentStaff.clinicId(), doctorId, day);
        if (number > MAX_NUMBER) {
            throw new DomainException(DomainError.APPOINTMENT_LIST_FULL);
        }
        requireOnlyOne(appointment, appointment.getPatientId(), doctorId, day);
        appointment.place(doctorId, day, number);
    }

    /** APT-9: one open appointment for a patient, whichever of their files, or for a name with its mobile, in a doctor's day. */
    private void requireOnlyOne(Appointment appointment, Long file, long doctorId, LocalDate day) {
        List<Long> theirs = file == null ? List.of() : filesOf(file);
        if (appointments.findByDoctorIdAndDayOrderByNumberAsc(doctorId, day).stream()
                .anyMatch(row -> !row.getId().equals(appointment.getId()) && row.getStatus().isOpen()
                        && (file == null ? sameCaller(row, appointment) : theirs.contains(row.getPatientId())))) {
            throw new DomainException(DomainError.APPOINTMENT_EXISTS);
        }
    }

    private boolean sameCaller(Appointment one, Appointment other) {
        return one.getPatientId() == null && one.getPhone().equals(other.getPhone())
                && spelling.normalize(one.getFullName()).equals(spelling.normalize(other.getFullName()));
    }

    /** Writes the change, its step and the access log; {@code from} is null for a new line. */
    private AppointmentResponse saved(Appointment appointment, AppointmentStatus from) {
        try {
            appointments.saveAndFlush(appointment);
        } catch (DataIntegrityViolationException e) {
            // Two steps on two appointments of one patient, at the same moment.
            if (String.valueOf(e.getMostSpecificCause().getMessage()).contains("ux_appointment_open_patient")) {
                throw new DomainException(DomainError.APPOINTMENT_EXISTS);
            }
            throw e;
        }
        events.save(new AppointmentEvent(appointment, from, null, CurrentStaff.caller().userId()));
        AppointmentResponse answer = views.of(appointment, isOwn(appointment.getDoctorId()));
        if (answer.patientId() != null) {
            accessLog.recordStaffAccess(AuditAction.CHANGE_APPOINTMENT, List.of(answer.patientId()));
        }
        return answer;
    }
}
