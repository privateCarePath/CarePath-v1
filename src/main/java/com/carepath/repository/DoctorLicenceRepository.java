package com.carepath.repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import com.carepath.licence.DoctorLicence;
import com.carepath.licence.LicenceHolder;
import com.carepath.licence.LicenceRow;
import com.carepath.licence.LicenceState;
import com.carepath.licence.SameNumberRow;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Licence requests. Not tenant-scoped, so it extends the bare {@link Repository} and inherits no unscoped
 * reads: a staff query names the caller's login, and the rest are the operator's.
 */
public interface DoctorLicenceRepository extends Repository<DoctorLicence, Long> {

    /**
     * The operator's list: each doctor's latest request, in one state, from the doctors who work at a clinic
     * that is pending or verified (LIC-14).
     */
    String LISTED = """
              FROM doctor_licence l
              JOIN app_user u ON u.id = l.app_user_id
              JOIN facility f ON f.id = l.clinic_id
              JOIN staff_role r ON r.app_user_id = l.app_user_id AND r.clinic_id = l.clinic_id
                               AND r.staff_type = 'DOCTOR' AND r.status = 'ACTIVE'
             WHERE l.state = :state
               AND f.verification_status IN ('PENDING', 'VERIFIED')
               AND NOT EXISTS (SELECT 1 FROM doctor_licence newer
                                WHERE newer.app_user_id = l.app_user_id AND newer.id > l.id
                                  AND newer.state <> 'REPLACED')
            """;

    String LIST_COLUMNS = """
            SELECT l.id AS "id", u.full_name AS "fullName", f.id AS "clinicId", f.name AS "clinicName",
                   r.specialty AS "specialty", l.syndicate AS "syndicate", l.number AS "number",
                   l.submitted_at AS "sentAt"
            """;

    DoctorLicence saveAndFlush(DoctorLicence licence);

    /** Where this login stands: its newest request that wasn't replaced. */
    @Query("select l from DoctorLicence l where l.appUserId = :appUserId and l.state <> 'REPLACED' "
            + "order by l.id desc limit 1")
    Optional<DoctorLicence> findLatest(@Param("appUserId") long appUserId);

    @Query("select count(l) > 0 from DoctorLicence l where l.appUserId = :appUserId and l.state = 'VERIFIED'")
    boolean isVerified(@Param("appUserId") long appUserId);

    /** At most one: a login has one waiting or verified request. */
    @Query("select l.id from DoctorLicence l where l.appUserId = :appUserId and l.state = 'VERIFIED'")
    Optional<Long> findVerifiedId(@Param("appUserId") long appUserId);

    /** The login's waiting or verified request, locked until the transaction ends. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from DoctorLicence l where l.appUserId = :appUserId and l.state in ('PENDING', 'VERIFIED')")
    Optional<DoctorLicence> lockOpen(@Param("appUserId") long appUserId);

    /** Whether the request is for this licence, however the number is spelled: the database's own rule (V8). */
    @Query(value = "select exists (select 1 from doctor_licence where id = :id and syndicate = :syndicate "
            + "and number_key = carepath_license_key(:number))", nativeQuery = true)
    boolean isSameLicence(@Param("id") long id, @Param("syndicate") String syndicate, @Param("number") String number);

    /** The doctor sent another number while this one waited (LIC-8). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update DoctorLicence l set l.state = 'REPLACED' where l.id = :id and l.state = 'PENDING'")
    int replace(@Param("id") long id);

    /** The doctor's specialty changed, so a new request takes this one's place, verified or not (LIC-5). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update DoctorLicence l set l.state = 'REPLACED', l.decidedAt = null "
            + "where l.id = :id and l.state in ('PENDING', 'VERIFIED')")
    int replaceOpen(@Param("id") long id);

    // --- the operator's ------------------------------------------------------------------------

    Optional<DoctorLicence> findById(Long id);

    @NativeQuery(LIST_COLUMNS + LISTED + """
               AND (l.submitted_at, l.id) > (:at, :id) ORDER BY l.submitted_at, l.id LIMIT :limit
            """)
    List<LicenceRow> findListedOldestFirst(@Param("state") String state, @Param("at") OffsetDateTime at,
                                           @Param("id") long id, @Param("limit") int limit);

    @NativeQuery(LIST_COLUMNS + LISTED + """
               AND (l.submitted_at, l.id) < (:at, :id) ORDER BY l.submitted_at DESC, l.id DESC LIMIT :limit
            """)
    List<LicenceRow> findListedNewestFirst(@Param("state") String state, @Param("at") OffsetDateTime at,
                                           @Param("id") long id, @Param("limit") int limit);

    @NativeQuery("SELECT count(*) " + LISTED)
    long countListed(@Param("state") String state);

    /** Who sent the request. Also someone who has left since: their last doctor role says the specialty. */
    @NativeQuery("""
            SELECT u.full_name AS "fullName", u.email AS "email", r.specialty AS "specialty", f.id AS "clinicId",
                   f.name AS "clinicName", f.phone AS "clinicPhone", f.verification_status AS "clinicStatus"
              FROM doctor_licence l
              JOIN app_user u ON u.id = l.app_user_id
              JOIN facility f ON f.id = l.clinic_id
              LEFT JOIN LATERAL (SELECT specialty FROM staff_role
                                  WHERE app_user_id = l.app_user_id AND clinic_id = l.clinic_id
                                    AND staff_type = 'DOCTOR'
                                  ORDER BY status = 'ACTIVE' DESC, id DESC LIMIT 1) r ON true
             WHERE l.id = :id
            """)
    LicenceHolder findHolder(@Param("id") long id);

    /** The latest request of every other login with this syndicate and number, verified ones first (LIC-11). */
    @NativeQuery("""
            SELECT s.id AS "id", u.full_name AS "fullName", f.name AS "clinicName", s.state AS "state"
              FROM (SELECT DISTINCT ON (o.app_user_id) o.*
                      FROM doctor_licence l
                      JOIN doctor_licence o ON o.syndicate = l.syndicate AND o.number_key = l.number_key
                                           AND o.app_user_id <> l.app_user_id AND o.state <> 'REPLACED'
                     WHERE l.id = :id
                     ORDER BY o.app_user_id, o.id DESC) s
              JOIN app_user u ON u.id = s.app_user_id
              JOIN facility f ON f.id = s.clinic_id
             ORDER BY s.state = 'VERIFIED' DESC, s.id DESC
             LIMIT :limit
            """)
    List<SameNumberRow> findSameNumber(@Param("id") long id, @Param("limit") int limit);

    @Query("select l from DoctorLicence l where l.appUserId = :appUserId order by l.id desc limit :limit")
    List<DoctorLicence> findRecent(@Param("appUserId") long appUserId, @Param("limit") int limit);

    /** One decision, only while the request is still in {@code from}. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update DoctorLicence l set l.state = :to, l.reason = :reason, l.decidedAt = :at "
            + "where l.id = :id and l.state = :from")
    int decide(@Param("id") long id, @Param("from") LicenceState from, @Param("to") LicenceState to,
               @Param("reason") String reason, @Param("at") OffsetDateTime at);
}
