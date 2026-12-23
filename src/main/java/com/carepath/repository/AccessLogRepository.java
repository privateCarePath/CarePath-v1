package com.carepath.repository;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;

import com.carepath.domain.AccessLog;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.query.Param;

/**
 * Insert-and-read access to {@code access_log}; there is no update or delete path.
 * Not tenant-scoped (the row is not a tenant entity), so every query names the
 * clinic explicitly.
 */
public interface AccessLogRepository extends JpaRepository<AccessLog, Long> {

    /**
     * {@code [patient id, person id]} for each given patient registered at the clinic; the person is null
     * on a file without an ID.
     * A patient of another clinic is simply absent, which the writer treats as a failure.
     */
    @NativeQuery("SELECT id, person_id FROM patient WHERE facility_id = :facilityId AND id IN (:patientIds)")
    List<Object[]> personIdsOfPatients(@Param("facilityId") Long facilityId,
                                       @Param("patientIds") Collection<Long> patientIds);

    /**
     * {@code [id, timestamp, action, actor name, actor staff types, actor type]} of the clinic's
     * rows for one patient, newest first. The actor's name is joined within the same clinic only.
     */
    @NativeQuery("""
            SELECT a.id, a."timestamp", a.action, u.full_name, a.actor_staff_types, a.actor_type
            FROM access_log a
            LEFT JOIN app_user u ON u.id = a.user_id AND u.facility_id = a.facility_id
            WHERE a.facility_id = :facilityId AND a.patient_id = :patientId
            ORDER BY a."timestamp" DESC, a.id DESC
            LIMIT :limit""")
    List<Object[]> firstPage(@Param("facilityId") Long facilityId, @Param("patientId") Long patientId,
                             @Param("limit") int limit);

    /** As {@link #firstPage}, strictly after the row at {@code (at, id)} in that order. */
    @NativeQuery("""
            SELECT a.id, a."timestamp", a.action, u.full_name, a.actor_staff_types, a.actor_type
            FROM access_log a
            LEFT JOIN app_user u ON u.id = a.user_id AND u.facility_id = a.facility_id
            WHERE a.facility_id = :facilityId AND a.patient_id = :patientId
              AND (a."timestamp", a.id) < (:at, :id)
            ORDER BY a."timestamp" DESC, a.id DESC
            LIMIT :limit""")
    List<Object[]> pageAfter(@Param("facilityId") Long facilityId, @Param("patientId") Long patientId,
                             @Param("at") OffsetDateTime at, @Param("id") Long id, @Param("limit") int limit);
}
