package com.carepath.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.carepath.portal.PortalAllergyRow;
import com.carepath.portal.PortalAnswerRow;
import com.carepath.portal.PortalReviewRow;
import com.carepath.share.OpenShare;
import com.carepath.share.RecordShareRequest;
import com.carepath.share.SharedVisitRow;

import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * What a patient shared with a doctor: what they see themselves in the portal, less what was withdrawn (SHR-6).
 * Native, and off the share like {@link PortalVisitRepository} is off the link: every query starts from
 * {@link OpenShare#FOR_DOCTOR}, so no staff code can reach another clinic's row without a share that is open now.
 */
public interface SharedRecordRepository extends Repository<RecordShareRequest, Long> {

    /** When the doctor's open share for this file ends, or empty when there is none. */
    @NativeQuery(OpenShare.FOR_DOCTOR + "SELECT o.expires_at FROM open_share o")
    Optional<Instant> findOpenUntil(@Param("fileId") long fileId, @Param("clinicId") long clinicId,
                                    @Param("doctorId") long doctorId);

    /** Newest first. Not the ones the doctor kept from the patient, and not the voided ones, reported or not. */
    @NativeQuery(OpenShare.FOR_DOCTOR + """
            SELECT v.id AS "id", v.facility_id AS "facilityId", w.full_name AS "doctorName",
                   v.doctor_specialty_snapshot AS "doctorSpecialty", t.name AS "departmentName",
                   v.visit_datetime AS "visitDatetime", v.diagnosis AS "diagnosis", v.notes AS "notes",
                   v.amends_visit_id AS "amendsVisitId", v.amendment_reason AS "amendmentReason",
                   v.created_at AS "createdAt"
            FROM open_share o
            """ + OpenShare.FILES + """
            JOIN visit v ON v.patient_id = h.id AND v.facility_id = h.facility_id AND v.patient_visible
            JOIN app_user w ON w.id = v.doctor_id
            LEFT JOIN department t ON t.id = v.department_id
            WHERE NOT EXISTS (SELECT 1 FROM voided_visit x WHERE x.visit_id = v.id)
            ORDER BY v.visit_datetime DESC, v.id DESC""")
    List<SharedVisitRow> findVisits(@Param("fileId") long fileId, @Param("clinicId") long clinicId,
                                    @Param("doctorId") long doctorId);

    /** This patient's own reports of those visits. One they confirmed says nothing here. */
    @NativeQuery(OpenShare.FOR_DOCTOR + """
            SELECT r.visit_id AS "visitId", r.state AS "state", r.dispute_reason AS "reason",
                   r.dispute_detail AS "detail", r.created_at AS "reviewedAt"
            FROM open_share o
            """ + OpenShare.FILES + """
            JOIN visit v ON v.patient_id = h.id AND v.facility_id = h.facility_id AND v.patient_visible
            JOIN visit_review r ON r.visit_id = v.id AND r.facility_id = v.facility_id AND r.state = 'DISPUTED'
                 AND r.created_by_account_id = o.patient_account_id
            WHERE NOT EXISTS (SELECT 1 FROM voided_visit x WHERE x.visit_id = v.id)""")
    List<PortalReviewRow> findReports(@Param("fileId") long fileId, @Param("clinicId") long clinicId,
                                      @Param("doctorId") long doctorId);

    /** The clinics' answers to those reports, oldest first. A voided correction takes its reason with it. */
    @NativeQuery(OpenShare.FOR_DOCTOR + """
            SELECT r.visit_id AS "visitId", n.kind AS "kind", n.body AS "body", n.created_at AS "createdAt"
            FROM open_share o
            """ + OpenShare.FILES + """
            JOIN visit v ON v.patient_id = h.id AND v.facility_id = h.facility_id AND v.patient_visible
            JOIN visit_review r ON r.visit_id = v.id AND r.facility_id = v.facility_id AND r.state = 'DISPUTED'
                 AND r.created_by_account_id = o.patient_account_id
            JOIN visit_review_response n ON n.visit_review_id = r.id AND n.facility_id = r.facility_id
            WHERE NOT EXISTS (SELECT 1 FROM voided_visit x WHERE x.visit_id = v.id)
              AND (n.kind <> 'CORRECTION'
                   OR NOT EXISTS (SELECT 1 FROM voided_visit x WHERE x.visit_id = n.correction_visit_id))
            ORDER BY n.created_at, n.id""")
    List<PortalAnswerRow> findAnswers(@Param("fileId") long fileId, @Param("clinicId") long clinicId,
                                      @Param("doctorId") long doctorId);

    /**
     * Every line, and one empty row for a file without any, so that each shared clinic has an answer. The lines that
     * ended come without their text, as in {@link PortalAllergyRepository#findMine}.
     */
    @NativeQuery(OpenShare.FOR_DOCTOR + """
            SELECT k.id AS "facilityId", k.name AS "clinic", y.id AS "id", y.kind AS "kind",
                   CASE WHEN x.id IS NULL THEN y.substance END AS "substance",
                   CASE WHEN x.id IS NULL THEN y.reaction END AS "reaction",
                   y.created_at AS "recordedAt", x.id IS NOT NULL AS "ended"
            FROM open_share o
            """ + OpenShare.FILES + """
            JOIN facility k ON k.id = p.facility_id
            LEFT JOIN allergy_entry y ON y.patient_id = h.id AND y.facility_id = h.facility_id
            LEFT JOIN allergy_entry_end x ON x.entry_id = y.id AND x.facility_id = y.facility_id""")
    List<PortalAllergyRow> findAllergies(@Param("fileId") long fileId, @Param("clinicId") long clinicId,
                                         @Param("doctorId") long doctorId);
}
