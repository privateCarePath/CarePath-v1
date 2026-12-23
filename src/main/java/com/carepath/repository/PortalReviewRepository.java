package com.carepath.repository;

import java.time.OffsetDateTime;
import java.util.List;

import com.carepath.portal.PatientAccountLink;
import com.carepath.portal.PortalAnswerRow;
import com.carepath.portal.PortalReviewRow;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * A patient's reviews of their visits. Native, and off the link like {@link PortalVisitRepository},
 * because the portal binds no tenant: the reads start from the account's active links, and for the
 * insert the caller has already found the visit among the account's own.
 */
public interface PortalReviewRepository extends Repository<PatientAccountLink, Long> {

    /**
     * The account's own reviews of the visits it can read, those of a linked file ({@code h}) included. A
     * visit can also carry the review of a patient it was linked to by mistake: that one is not theirs.
     */
    @NativeQuery("""
            SELECT r.visit_id AS "visitId", r.state AS "state", r.dispute_reason AS "reason",
                   r.dispute_detail AS "detail", r.created_at AS "reviewedAt"
            FROM patient_account_link l
            JOIN patient h ON h.facility_id = l.facility_id AND (h.id = l.patient_id OR h.main_patient_id = l.patient_id)
            JOIN visit v ON v.patient_id = h.id AND v.facility_id = h.facility_id
            JOIN visit_review r ON r.visit_id = v.id AND r.facility_id = v.facility_id
                 AND r.created_by_account_id = l.patient_account_id
            WHERE l.patient_account_id = :accountId AND l.unlinked_at IS NULL AND v.patient_visible""")
    List<PortalReviewRow> findReviews(@Param("accountId") long accountId);

    /**
     * The clinic's answers to those reviews, oldest first, without who wrote them. A CORRECTION answer is the
     * correction's reason, so a voided version leaves it out, like the rest of its clinical text. It also goes
     * when the correction itself is voided.
     */
    @NativeQuery("""
            SELECT r.visit_id AS "visitId", a.kind AS "kind", a.body AS "body", a.created_at AS "createdAt"
            FROM patient_account_link l
            JOIN patient h ON h.facility_id = l.facility_id AND (h.id = l.patient_id OR h.main_patient_id = l.patient_id)
            JOIN visit v ON v.patient_id = h.id AND v.facility_id = h.facility_id
            JOIN visit_review r ON r.visit_id = v.id AND r.facility_id = v.facility_id
                 AND r.created_by_account_id = l.patient_account_id
            JOIN visit_review_response a ON a.visit_review_id = r.id AND a.facility_id = r.facility_id
            LEFT JOIN voided_visit w ON w.visit_id = v.id
            LEFT JOIN voided_visit c ON c.visit_id = a.correction_visit_id
            WHERE l.patient_account_id = :accountId AND l.unlinked_at IS NULL AND v.patient_visible
              AND (a.kind <> 'CORRECTION' OR (w.visit_id IS NULL AND c.visit_id IS NULL))
            ORDER BY a.created_at, a.id""")
    List<PortalAnswerRow> findAnswers(@Param("accountId") long accountId);

    /** One review per visit and patient: returns 0, and writes nothing, when they already reviewed it. */
    @Modifying
    @NativeQuery("""
            INSERT INTO visit_review (facility_id, visit_id, state, dispute_reason, dispute_detail,
                                      created_by_account_id, created_at)
            VALUES (:facilityId, :visitId, :state, :reason, :detail, :accountId, :createdAt)
            ON CONFLICT (visit_id, created_by_account_id) DO NOTHING""")
    int insert(@Param("facilityId") long facilityId, @Param("visitId") long visitId, @Param("state") String state,
               @Param("reason") String reason, @Param("detail") String detail, @Param("accountId") long accountId,
               @Param("createdAt") OffsetDateTime createdAt);
}
