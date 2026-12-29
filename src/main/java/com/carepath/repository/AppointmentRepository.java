package com.carepath.repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.carepath.appointment.Appointment;
import com.carepath.appointment.AppointmentStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** The bound clinic's appointments. Tenant-scoped; never deleted. */
public interface AppointmentRepository extends TenantScopedRepository<Appointment, Long> {

    /** One doctor's day, by number. At most as many rows as numbers are given in a day. */
    List<Appointment> findByDoctorIdAndDayOrderByNumberAsc(Long doctorId, LocalDate day);

    /** The appointment, locked until the transaction ends: two changes of one appointment run one at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Appointment a where a.id = :id")
    Optional<Appointment> lockById(@Param("id") Long id);

    /** Those of these files that are in one of these states in a doctor's day, locked, by number. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Appointment a where a.doctorId = :doctorId and a.day = :day "
            + "and a.patientId in :patientIds and a.status in :statuses order by a.number")
    List<Appointment> lockOfPatient(@Param("doctorId") Long doctorId, @Param("day") LocalDate day,
                                    @Param("patientIds") Collection<Long> patientIds,
                                    @Param("statuses") Collection<AppointmentStatus> statuses);

    /** The doctors whose lists still have someone on them, from this day on. */
    @Query("select distinct a.doctorId from Appointment a where a.day >= :from and a.status in :statuses")
    List<Long> findDoctorsWith(@Param("from") LocalDate from, @Param("statuses") Collection<AppointmentStatus> statuses);

    boolean existsByDoctorId(Long doctorId);
}
