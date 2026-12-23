package com.carepath.repository;

import java.time.OffsetDateTime;

import com.carepath.portal.PatientAccountLink;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * A patient's reviews of their visits. Native, and off the link like {@link PortalVisitRepository},
 * because the portal binds no tenant: the caller has already found the visit among the account's own.
 */
public interface PortalReviewRepository extends Repository<PatientAccountLink, Long> {

    /** One review per visit: returns 0, and writes nothing, when the visit already has one. */
    @Modifying
    @NativeQuery("""
            INSERT INTO visit_review (facility_id, visit_id, state, dispute_reason, dispute_detail,
                                      created_by_account_id, created_at)
            VALUES (:facilityId, :visitId, :state, :reason, :detail, :accountId, :createdAt)
            ON CONFLICT (visit_id) DO NOTHING""")
    int insert(@Param("facilityId") long facilityId, @Param("visitId") long visitId, @Param("state") String state,
               @Param("reason") String reason, @Param("detail") String detail, @Param("accountId") long accountId,
               @Param("createdAt") OffsetDateTime createdAt);
}
