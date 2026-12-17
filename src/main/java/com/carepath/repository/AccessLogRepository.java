package com.carepath.repository;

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
     * {@code [patient id, person id]} for each given patient registered at the clinic.
     * A patient of another clinic is simply absent, which the writer treats as a failure.
     */
    @NativeQuery("SELECT id, person_id FROM patient WHERE facility_id = :facilityId AND id IN (:patientIds)")
    List<Object[]> personIdsOfPatients(@Param("facilityId") Long facilityId,
                                       @Param("patientIds") Collection<Long> patientIds);
}
