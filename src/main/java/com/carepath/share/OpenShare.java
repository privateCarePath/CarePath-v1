package com.carepath.share;

/**
 * The one narrow way from a doctor to another clinic's record (D32): "this share is open now, for this doctor and
 * this file", written once. No tenant filter is opened for it. Every query that reads what a patient shared starts with
 * {@link #FOR_DOCTOR}, and an architecture test holds it to that.
 */
public final class OpenShare {

    /**
     * What has to be true of the account and the doctor, for a share or a request {@code s}. The file still belongs to
     * the account's person. The row names one role, one licence decision and one password of the doctor's login, so a new one of
     * any of them doesn't count. An administrator can set a doctor's password, and the patient agreed to the doctor.
     */
    public static final String STILL_GOOD = """
            JOIN patient b ON b.id = s.patient_id AND b.facility_id = s.facility_id AND b.person_id = a.person_id
            JOIN facility f ON f.id = s.facility_id AND f.verification_status = 'VERIFIED'
            JOIN app_user u ON u.id = s.app_user_id AND u.facility_id = s.facility_id AND u.active
                 AND u.credential_version = s.doctor_credential_version
            JOIN staff_role r ON r.id = s.staff_role_id AND r.app_user_id = s.app_user_id
                 AND r.clinic_id = s.facility_id AND r.staff_type = 'DOCTOR' AND r.status = 'ACTIVE'
            JOIN doctor_licence d ON d.id = s.doctor_licence_id AND d.app_user_id = s.app_user_id
                 AND d.state = 'VERIFIED'
            """;

    /** The shares {@code s} that stand now (SHR-9, SHR-10). Each condition is read from the database every time. */
    public static final String STANDING = """
            FROM record_share s
            JOIN patient_account a ON a.id = s.patient_account_id AND a.status = 'ACTIVE'
                 AND a.credential_version = s.credential_version
            """ + STILL_GOOD + """
            WHERE s.expires_at > now()
              AND NOT EXISTS (SELECT 1 FROM record_share_end e WHERE e.share_id = s.id)
            """;

    /** {@code :fileId}, {@code :clinicId} and {@code :doctorId} are the file, and the caller's clinic and login. */
    public static final String FOR_DOCTOR = "WITH open_share AS (SELECT s.id, s.patient_account_id, s.expires_at "
            + STANDING + " AND s.patient_id = :fileId AND s.facility_id = :clinicId AND s.app_user_id = :doctorId) ";

    /**
     * From the open share {@code o} to the files the patient agreed to: only by the very link they agreed to, while
     * it is active. {@code h} is that link's file, or an emergency file linked to it (EMG-13).
     */
    public static final String FILES = """
            JOIN record_share_clinic c ON c.share_id = o.id
            JOIN patient_account_link l ON l.id = c.patient_account_link_id AND l.facility_id = c.facility_id
                 AND l.patient_account_id = o.patient_account_id AND l.unlinked_at IS NULL
            JOIN patient p ON p.id = l.patient_id AND p.facility_id = l.facility_id
            JOIN patient h ON h.facility_id = p.facility_id AND (h.id = p.id OR h.main_patient_id = p.id)
            """;

    private OpenShare() {
    }
}
