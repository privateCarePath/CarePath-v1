package com.carepath.repository;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;

import com.carepath.portal.PatientAccountLink;
import com.carepath.portal.PortalAccessRow;

import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * What clinic staff did with the files one portal account reads now (PAL-2). The portal binds no tenant,
 * so the account's active links are the scope. It is never searched by person: that would name clinics
 * that aren't linked to the account.
 */
public interface PortalAccessLogRepository extends Repository<PatientAccountLink, Long> {

    /**
     * Newest first, strictly after the row at {@code (at, id)}. {@code h} is the file a row is about: the
     * account's own ({@code p}), or an emergency file a doctor linked to it. An action that wrote a row on
     * both, in one transaction and so at one time, comes back once (PAL-8). Linking files is read from the
     * account's own file only: an emergency file may have been linked to another patient first. Each file
     * gives its newest rows through {@code ix_access_log_patient}, so a long log isn't read whole.
     */
    @NativeQuery("""
            SELECT e.id AS "id", e.at AS "at", f.name AS "clinic", e.staff_types AS "staffTypes",
                   e.action AS "action"
            FROM patient_account_link l
            JOIN patient p ON p.id = l.patient_id AND p.facility_id = l.facility_id
            JOIN patient h ON h.facility_id = p.facility_id AND (h.id = p.id OR h.main_patient_id = p.id)
            JOIN facility f ON f.id = p.facility_id
            CROSS JOIN LATERAL (
                SELECT a.id, a."timestamp" AS at, a.actor_staff_types AS staff_types, a.action
                FROM access_log a
                WHERE a.patient_id = h.id AND a.facility_id = h.facility_id
                  AND a.actor_type = 'STAFF' AND a.action IN (:actions)
                  AND (a."timestamp", a.id) < (:at, :id)
                  AND (h.id = p.id
                      OR (a.action NOT IN ('PATIENT_FILES_LINKED', 'PATIENT_FILES_UNLINKED') AND NOT EXISTS (
                          SELECT 1 FROM access_log m
                          WHERE m.patient_id = p.id AND m.facility_id = p.facility_id
                            AND m."timestamp" = a."timestamp" AND m.user_id = a.user_id AND m.action = a.action)))
                ORDER BY a."timestamp" DESC, a.id DESC
                LIMIT :limit) e
            WHERE l.patient_account_id = :accountId AND l.unlinked_at IS NULL
            ORDER BY e.at DESC, e.id DESC
            LIMIT :limit""")
    List<PortalAccessRow> findPage(@Param("accountId") long accountId, @Param("actions") Collection<String> actions,
                                   @Param("at") OffsetDateTime at, @Param("id") long id, @Param("limit") int limit);
}
