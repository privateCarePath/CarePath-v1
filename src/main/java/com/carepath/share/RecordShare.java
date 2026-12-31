package com.carepath.share;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Generated;
import org.hibernate.annotations.Immutable;
import org.hibernate.generator.EventType;

/**
 * A patient agreed that one doctor reads their record (SHR-5). Never changed: the table refuses it. It ends by itself,
 * by a row in {@code record_share_end}, or when something it was agreed to under no longer holds ({@link OpenShare}).
 */
@Entity
@Immutable
@Table(name = "record_share")
public class RecordShare {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "request_id", nullable = false, updatable = false)
    private Long requestId;

    @Column(name = "patient_account_id", nullable = false, updatable = false)
    private Long patientAccountId;

    @Column(name = "credential_version", nullable = false, updatable = false)
    private int credentialVersion;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private Long facilityId;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private Long patientId;

    @Column(name = "app_user_id", nullable = false, updatable = false)
    private Long appUserId;

    @Column(name = "staff_role_id", nullable = false, updatable = false)
    private Long staffRoleId;

    @Column(name = "doctor_licence_id", nullable = false, updatable = false)
    private Long doctorLicenceId;

    @Column(name = "doctor_credential_version", nullable = false, updatable = false)
    private int doctorCredentialVersion;

    @Column(name = "consent_version", nullable = false, updatable = false, length = 40)
    private String consentVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "consent_language", nullable = false, updatable = false, length = 2)
    private ShareLanguage consentLanguage;

    /** The database's clock, which the access log uses too: an opening is told from the ones of an older share by it. */
    @Generated(event = EventType.INSERT)
    @Column(name = "agreed_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime agreedAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private OffsetDateTime expiresAt;

    protected RecordShare() {
    }

    static RecordShare agreedTo(RecordShareRequest request, long patientAccountId, int credentialVersion,
                                ShareLanguage language) {
        RecordShare share = new RecordShare();
        share.requestId = request.getId();
        share.patientAccountId = patientAccountId;
        share.credentialVersion = credentialVersion;
        share.facilityId = request.getFacilityId();
        share.patientId = request.getPatientId();
        share.appUserId = request.getAppUserId();
        share.staffRoleId = request.getStaffRoleId();
        share.doctorLicenceId = request.getDoctorLicenceId();
        share.doctorCredentialVersion = request.getDoctorCredentialVersion();
        share.consentVersion = ConsentText.VERSION;
        share.consentLanguage = language;
        share.expiresAt = request.shareUntil();
        return share;
    }

    public Long getId() {
        return id;
    }

    @Override
    public String toString() {
        return "RecordShare[id=" + id + "]";
    }
}
