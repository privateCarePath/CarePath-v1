package com.carepath.repository;

import java.util.List;

import com.carepath.portal.PatientAccountLink;
import com.carepath.portal.PortalVisitRow;

import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The visits a portal account may read (POR-9). Native, because the portal binds no tenant: the
 * account's active links are the scope, so they are where the query starts. It hangs off the link,
 * not the visit, so no staff code can reach a visit through it.
 */
public interface PortalVisitRepository extends Repository<PatientAccountLink, Long> {

    /**
     * Newest first; visits the doctor kept from the patient are left out. A voided version is left out too,
     * unless this patient reported it: then it comes back as withdrawn, without its clinical text.
     *
     * <p>{@code h} is the file that holds the visit: the account's own ({@code p}), or an emergency file a
     * doctor linked to it (EMG-13). A row names the account's file, the one the patient has access to.
     */
    @NativeQuery("""
            SELECT v.id AS "id", v.facility_id AS "facilityId", p.id AS "patientId",
                   p.person_id AS "personId", f.name AS "clinic", u.full_name AS "doctorName",
                   v.doctor_specialty_snapshot AS "doctorSpecialty", d.name AS "departmentName",
                   v.visit_datetime AS "visitDatetime",
                   CASE WHEN w.visit_id IS NULL THEN v.diagnosis END AS "diagnosis",
                   CASE WHEN w.visit_id IS NULL THEN v.notes END AS "notes",
                   v.amends_visit_id AS "amendsVisitId",
                   CASE WHEN w.visit_id IS NULL THEN v.amendment_reason END AS "amendmentReason",
                   v.created_at AS "createdAt", w.visit_id IS NOT NULL AS "withdrawn"
            FROM patient_account_link l
            JOIN patient p ON p.id = l.patient_id AND p.facility_id = l.facility_id
            JOIN patient h ON h.facility_id = p.facility_id AND (h.id = p.id OR h.main_patient_id = p.id)
            JOIN visit v ON v.patient_id = h.id AND v.facility_id = h.facility_id
            JOIN facility f ON f.id = v.facility_id
            JOIN app_user u ON u.id = v.doctor_id
            LEFT JOIN department d ON d.id = v.department_id
            LEFT JOIN voided_visit w ON w.visit_id = v.id
            WHERE l.patient_account_id = :accountId AND l.unlinked_at IS NULL AND v.patient_visible
              AND (w.visit_id IS NULL
                   OR EXISTS (SELECT 1 FROM visit_review r WHERE r.visit_id = v.id AND r.state = 'DISPUTED'
                              AND r.created_by_account_id = l.patient_account_id))
            ORDER BY v.visit_datetime DESC, v.id DESC""")
    List<PortalVisitRow> findVisible(@Param("accountId") long accountId);
}
