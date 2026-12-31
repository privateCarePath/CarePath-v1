package com.carepath.share;

/**
 * The one narrow way from a doctor to another clinic's record (D32): "this share is open now, for this doctor and
 * this file", written once. No tenant filter is opened for it. Every query that reads what a patient shared starts with
 * {@link #FOR_DOCTOR}, and an architecture test holds it to that.
 */
public final class OpenShare {

    /**
     * The shares {@code s} that stand now (SHR-9, SHR-10). Each condition is read from the database every time. A
     * share names one role and one licence decision, so a new one of either doesn't bring it back.
     */
    public static final String STANDING = """
            FROM record_share s
            JOIN patient_account a ON a.id = s.patient_account_id AND a.status = 'ACTIVE'
                 AND a.credential_version = s.credential_version
            JOIN patient b ON b.id = s.patient_id AND b.facility_id = s.facility_id AND b.person_id = a.person_id
            JOIN facility f ON f.id = s.facility_id AND f.verification_status = 'VERIFIED'
            JOIN app_user u ON u.id = s.app_user_id AND u.facility_id = s.facility_id AND u.active
            JOIN staff_role r ON r.id = s.staff_role_id AND r.app_user_id = s.app_user_id
                 AND r.clinic_id = s.facility_id AND r.staff_type = 'DOCTOR' AND r.status = 'ACTIVE'
            JOIN doctor_licence d ON d.id = s.doctor_licence_id AND d.app_user_id = s.app_user_id
                 AND d.state = 'VERIFIED'
            WHERE s.expires_at > now()
              AND NOT EXISTS (SELECT 1 FROM record_share_end e WHERE e.share_id = s.id)
            """;

    /** {@code :fileId}, {@code :clinicId} and {@code :doctorId} are the file, and the caller's clinic and login. */
    public static final String FOR_DOCTOR = "WITH open_share AS (SELECT s.id, s.patient_account_id, s.expires_at "
            + STANDING + " AND s.patient_id = :fileId AND s.facility_id = :clinicId AND s.app_user_id = :doctorId) ";

    private OpenShare() {
    }
}
