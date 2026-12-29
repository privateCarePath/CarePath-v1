package com.carepath.appointment;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.carepath.audit.AccessLogWriter;
import com.carepath.audit.AuditAction;
import com.carepath.domain.AppUser;
import com.carepath.domain.StaffRole;
import com.carepath.domain.StaffType;
import com.carepath.patient.ArabicNameNormalizer;
import com.carepath.patient.PatientFiles;
import com.carepath.patient.Patient;
import com.carepath.repository.AppUserRepository;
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
import com.carepath.web.dto.BookAppointmentRequest;
import com.carepath.web.dto.MoveAppointmentRequest;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The bound clinic's appointments (design 2026-12-29): booking, the day's list, its steps and moving.
 *
 * <p>Two bookings into one list wait for each other on its counter ({@link AppointmentNumbers}); two changes of
 * one appointment wait on its row. The caller names the version they saw, so the second of two is told (APT-6).
 */
@Service
public class AppointmentService {

    /** Numbers a doctor's day can have. It keeps the list readable in one answer. */
    static final int MAX_NUMBER = 200;
    /** Before any clinic used CarePath. */
    private static final LocalDate FIRST_DAY = LocalDate.of(2020, 1, 1);

    private final AppointmentRepository appointments;
    private final AppointmentNumbers numbers;
    private final PatientRepository patients;
    private final PatientFiles files;
    private final AppUserRepository users;
    private final StaffRoleRepository roles;
    private final StaffGrants grants;
    private final ArabicNameNormalizer spelling;
    private final AppointmentViews views;
    private final AccessLogWriter accessLog;
    private final ClinicDay clinicDay;

    AppointmentService(AppointmentRepository appointments, AppointmentNumbers numbers, PatientRepository patients,
                       PatientFiles files, AppUserRepository users, StaffRoleRepository roles, StaffGrants grants,
                       ArabicNameNormalizer spelling, AppointmentViews views, AccessLogWriter accessLog,
                       ClinicDay clinicDay) {
        this.appointments = appointments;
        this.numbers = numbers;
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
        List<AppointmentResponse> rows = views.of(appointments.findByDoctorIdAndDayOrderByNumberAsc(doctorId, day));
        accessLog.recordStaffAccessOnceSince(ClinicDay.startOf(today), AuditAction.SEARCH_RESULT_SHOWN,
                rows.stream().map(AppointmentResponse::patientId).filter(Objects::nonNull).toList());
        return new AppointmentDayResponse(day, today, rows);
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
        return saved(booking);
    }

    /** Takes the next step, or a step back (APT-5, APT-6). */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @Transactional
    public AppointmentResponse step(long id, AppointmentStatusRequest request) {
        Appointment appointment = lock(reach(), id, request.version());
        AppointmentStatus from = appointment.getStatus();
        AppointmentStatus to = request.to();
        boolean arrives = to == AppointmentStatus.WAITING && from != AppointmentStatus.WITH_DOCTOR;
        if (!from.canBecome(to) || (request.patientId() != null && !arrives)) {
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
        if (newFile) {
            appointment.nameFile(file);
            if (before != null) {
                // It leaves that file's appointments, so its log says so too (APT-12).
                accessLog.recordStaffAccess(AuditAction.CHANGE_APPOINTMENT, List.of(before));
            }
        }
        appointment.become(to, CurrentStaff.caller().userId());
        return saved(appointment);
    }

    /** To another day, doctor or time (APT-8). */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @Transactional
    public AppointmentResponse move(long id, MoveAppointmentRequest request) {
        Reach reach = reach();
        Appointment appointment = lock(reach, id, request.version());
        AppointmentStatus from = appointment.getStatus();
        if (from != AppointmentStatus.BOOKED && from != AppointmentStatus.WAITING && from != AppointmentStatus.NO_SHOW) {
            throw new DomainException(DomainError.APPOINTMENT_STEP_INVALID);
        }
        requireBookable(reach, request.doctorId(), request.day());
        boolean sameDay = appointment.getDay().equals(request.day());
        if (!sameDay || !appointment.getDoctorId().equals(request.doctorId())) {
            enter(appointment, request.doctorId(), request.day());
        } else if (!from.isOpen()) {
            requireOnlyOne(appointment, appointment.getPatientId(), request.doctorId(), request.day());
        }
        appointment.at(request.time());
        appointment.become(from == AppointmentStatus.WAITING && sameDay ? from : AppointmentStatus.BOOKED,
                CurrentStaff.caller().userId());
        return saved(appointment);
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
        List<Long> theirs = file == null ? List.of() : patients.findById(file)
                .map(patient -> files.together(patient).stream().map(Patient::getId).toList()).orElseThrow();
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

    private AppointmentResponse saved(Appointment appointment) {
        try {
            appointments.saveAndFlush(appointment);
        } catch (DataIntegrityViolationException e) {
            // Two steps on two appointments of one patient, at the same moment.
            if (String.valueOf(e.getMostSpecificCause().getMessage()).contains("ux_appointment_open_patient")) {
                throw new DomainException(DomainError.APPOINTMENT_EXISTS);
            }
            throw e;
        }
        AppointmentResponse answer = views.of(appointment);
        if (answer.patientId() != null) {
            accessLog.recordStaffAccess(AuditAction.CHANGE_APPOINTMENT, List.of(answer.patientId()));
        }
        return answer;
    }
}
