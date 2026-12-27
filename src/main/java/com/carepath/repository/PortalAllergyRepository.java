package com.carepath.repository;

import java.util.List;

import com.carepath.portal.PatientAccountLink;
import com.carepath.portal.PortalAllergyRow;

import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The allergies a portal account may read (ALG-12). Native, and it starts at the account's active links, for the
 * reasons {@link PortalVisitRepository} gives.
 */
public interface PortalAllergyRepository extends Repository<PatientAccountLink, Long> {

    /**
     * Every line of the patient's files, and one empty row for a file without any, so that each linked clinic has
     * an answer. {@code h} is the account's own file ({@code p}) or an emergency file linked to it. Lines that
     * ended come too, without their text: a removed allergy still outdates the "none known" before it (ALG-6).
     */
    @NativeQuery("""
            SELECT f.id AS "facilityId", f.name AS "clinic", e.id AS "id", e.kind AS "kind",
                   CASE WHEN x.id IS NULL THEN e.substance END AS "substance",
                   CASE WHEN x.id IS NULL THEN e.reaction END AS "reaction",
                   e.created_at AS "recordedAt", x.id IS NOT NULL AS "ended"
            FROM patient_account_link l
            JOIN patient p ON p.id = l.patient_id AND p.facility_id = l.facility_id
            JOIN facility f ON f.id = p.facility_id
            JOIN patient h ON h.facility_id = p.facility_id AND (h.id = p.id OR h.main_patient_id = p.id)
            LEFT JOIN allergy_entry e ON e.patient_id = h.id AND e.facility_id = h.facility_id
            LEFT JOIN allergy_entry_end x ON x.entry_id = e.id AND x.facility_id = e.facility_id
            WHERE l.patient_account_id = :accountId AND l.unlinked_at IS NULL""")
    List<PortalAllergyRow> findMine(@Param("accountId") long accountId);
}
