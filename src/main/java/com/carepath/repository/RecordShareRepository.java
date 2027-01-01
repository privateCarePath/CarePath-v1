package com.carepath.repository;

import java.util.Collection;
import java.util.List;

import com.carepath.share.OfferedClinicRow;
import com.carepath.share.OpenShare;
import com.carepath.share.PatientShareRow;
import com.carepath.share.RecordShare;
import com.carepath.share.ShareOpeningRow;
import com.carepath.share.SharedClinicRow;
import com.carepath.share.SharedNowRow;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * What patients agreed to, for the patient's own pages. Every query names the account, because the portal binds no
 * tenant. None of them reaches a share from before the account's last setup: whoever finished that one sees one clinic
 * only (POR-5), and the older shares name others. Nothing clinical is read here: that is {@link SharedRecordRepository}, for the doctor.
 */
public interface RecordShareRepository extends Repository<RecordShare, Long> {

    /** Written at once, so that the rows that name the share can follow. */
    RecordShare saveAndFlush(RecordShare share);

    /** The account's clinics, less the one that asks: its own record needs no sharing. */
    @NativeQuery("""
            SELECT f.id AS "id", f.name AS "name"
            FROM patient_account_link l JOIN facility f ON f.id = l.facility_id
            WHERE l.patient_account_id = :accountId AND l.unlinked_at IS NULL AND l.facility_id <> :askingClinicId
            ORDER BY f.name, f.id""")
    List<OfferedClinicRow> findOffered(@Param("accountId") long accountId, @Param("askingClinicId") long askingClinicId);

    /** What a yes would replace: the clinics still linked in the share that is open now with this doctor for this file. */
    @NativeQuery("SELECT k.name AS \"clinic\", o.expires_at AS \"expiresAt\" FROM (SELECT s.id, s.expires_at "
            + OpenShare.STANDING + " AND s.patient_account_id = :accountId AND s.app_user_id = :doctorId "
            + "AND s.patient_id = :fileId) o JOIN record_share_clinic c ON c.share_id = o.id "
            + "JOIN patient_account_link l ON l.id = c.patient_account_link_id AND l.unlinked_at IS NULL "
            + "JOIN facility k ON k.id = c.facility_id ORDER BY k.name, k.id")
    List<SharedNowRow> findSharedNow(@Param("accountId") long accountId, @Param("doctorId") long doctorId,
                                     @Param("fileId") long fileId);

    /** Each clinic by the link it has now, so that a later link isn't covered. */
    @Modifying
    @NativeQuery("""
            INSERT INTO record_share_clinic (share_id, facility_id, patient_account_link_id)
            SELECT :shareId, l.facility_id, l.id FROM patient_account_link l
            WHERE l.patient_account_id = :accountId AND l.unlinked_at IS NULL AND l.facility_id IN (:clinicIds)""")
    int addClinics(@Param("shareId") long shareId, @Param("accountId") long accountId,
                   @Param("clinicIds") Collection<Long> clinicIds);

    /** Ends the shares of this doctor and file whose time isn't over, before a newer one. */
    @Modifying
    @NativeQuery("""
            INSERT INTO record_share_end (share_id, reason)
            SELECT s.id, 'REPLACED' FROM record_share s
            WHERE s.app_user_id = :doctorId AND s.patient_id = :fileId AND s.expires_at > now()
            ON CONFLICT (share_id) DO NOTHING""")
    int replaceOpen(@Param("doctorId") long doctorId, @Param("fileId") long fileId);

    /** Writes nothing when it had already ended, or isn't this account's. */
    @Modifying
    @NativeQuery("""
            INSERT INTO record_share_end (share_id, reason)
            SELECT s.id, 'STOPPED' FROM record_share s
            JOIN patient_account pa ON pa.id = s.patient_account_id AND pa.credential_version = s.credential_version
            WHERE s.id = :shareId AND s.patient_account_id = :accountId AND s.expires_at > now()
            ON CONFLICT (share_id) DO NOTHING""")
    int stop(@Param("shareId") long shareId, @Param("accountId") long accountId);

    /** Whether it is in the account's list, open or over. */
    @NativeQuery("""
            SELECT EXISTS (SELECT 1 FROM record_share s
                JOIN patient_account pa ON pa.id = s.patient_account_id AND pa.credential_version = s.credential_version
                WHERE s.id = :shareId AND s.patient_account_id = :accountId)""")
    boolean isMine(@Param("shareId") long shareId, @Param("accountId") long accountId);

    /** The open ones, then the others; newest first in each. */
    @NativeQuery("SELECT s.id AS \"id\", u.full_name AS \"doctorName\", r.specialty AS \"doctorSpecialty\", "
            + "f.name AS \"clinic\", s.agreed_at AS \"agreedAt\", s.expires_at AS \"expiresAt\", "
            + "o.id IS NOT NULL AS \"open\", s.expires_at <= now() AS \"expired\", "
            + "e.reason AS \"endReason\", e.ended_at AS \"endedAt\" "
            + "FROM record_share s JOIN patient_account pa ON pa.id = s.patient_account_id "
            + "AND pa.credential_version = s.credential_version JOIN app_user u ON u.id = s.app_user_id JOIN staff_role r ON r.id = s.staff_role_id "
            + "JOIN facility f ON f.id = s.facility_id LEFT JOIN record_share_end e ON e.share_id = s.id "
            + "LEFT JOIN (SELECT s.id " + OpenShare.STANDING + " AND s.patient_account_id = :accountId) o ON o.id = s.id "
            + "WHERE s.patient_account_id = :accountId "
            + "ORDER BY (o.id IS NOT NULL) DESC, s.id DESC LIMIT :limit")
    List<PatientShareRow> findMine(@Param("accountId") long accountId, @Param("limit") int limit);

    @NativeQuery("""
            SELECT c.share_id AS "shareId", f.name AS "name", l.unlinked_at IS NULL AS "linked"
            FROM record_share s
            JOIN patient_account pa ON pa.id = s.patient_account_id AND pa.credential_version = s.credential_version
            JOIN record_share_clinic c ON c.share_id = s.id
            JOIN patient_account_link l ON l.id = c.patient_account_link_id
            JOIN facility f ON f.id = c.facility_id
            WHERE s.patient_account_id = :accountId AND s.id IN (:shareIds)
            ORDER BY f.name, f.id""")
    List<SharedClinicRow> findClinics(@Param("accountId") long accountId, @Param("shareIds") Collection<Long> shareIds);

    /**
     * The newest openings of each share, newest first. An opening is a line in the log of the doctor's clinic (SHR-11),
     * and belongs to the newest share that doctor had for the file then. It is counted by when it began and not by
     * whether the share had ended, so a reading that was under way when the patient pressed Stop shows too.
     */
    @NativeQuery("""
            SELECT t.share_id AS "shareId", t.opened_at AS "openedAt", t.total AS "total"
            FROM (SELECT s.id AS share_id, a."timestamp" AS opened_at,
                         CAST(count(*) OVER (PARTITION BY s.id) AS integer) AS total,
                         row_number() OVER (PARTITION BY s.id ORDER BY a."timestamp" DESC, a.id DESC) AS place
                  FROM record_share s
                  JOIN patient_account pa ON pa.id = s.patient_account_id AND pa.credential_version = s.credential_version
                  JOIN access_log a ON a.patient_id = s.patient_id AND a.facility_id = s.facility_id
                       AND a.user_id = s.app_user_id AND a.action = 'VIEW_SHARED_RECORD'
                       AND a."timestamp" >= s.agreed_at
                  WHERE s.patient_account_id = :accountId AND s.id IN (:shareIds)
                    AND NOT EXISTS (SELECT 1 FROM record_share n
                                    WHERE n.app_user_id = s.app_user_id AND n.patient_id = s.patient_id
                                      AND n.id > s.id AND n.agreed_at <= a."timestamp")) t
            WHERE t.place <= :limit
            ORDER BY t.share_id, t.place""")
    List<ShareOpeningRow> findOpenings(@Param("accountId") long accountId, @Param("shareIds") Collection<Long> shareIds,
                                       @Param("limit") int limit);
}
