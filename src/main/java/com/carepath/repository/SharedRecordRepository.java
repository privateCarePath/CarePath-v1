package com.carepath.repository;

import java.time.Instant;
import java.util.Optional;

import com.carepath.share.OpenShare;
import com.carepath.share.RecordShareRequest;

import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * What a patient shared with a doctor. Native, and off the share like {@link PortalVisitRepository} is off the link:
 * every query starts from {@link OpenShare#FOR_DOCTOR}, so no staff code can reach another clinic's row without a
 * share that is open now.
 */
public interface SharedRecordRepository extends Repository<RecordShareRequest, Long> {

    /** When the doctor's open share for this file ends, or empty when there is none. */
    @NativeQuery(OpenShare.FOR_DOCTOR + "SELECT o.expires_at FROM open_share o")
    Optional<Instant> findOpenUntil(@Param("fileId") long fileId, @Param("clinicId") long clinicId,
                                    @Param("doctorId") long doctorId);
}
