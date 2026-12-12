package eg.wmsolutions.hospital.operations;

import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/** One booked operation. Postponing never moves it: the booking is closed and, if a new time is given, a new one is made. */
@Entity
@Table(name = "surgeries")
public class Surgery extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_id", nullable = false)
    private UUID admissionId;

    @Column(name = "procedure_id", nullable = false)
    private UUID procedureId;

    @Column(name = "room_id", nullable = false)
    private UUID roomId;

    @Column(nullable = false, length = 120)
    private String surgeon;

    @Column(length = 120)
    private String anesthetist;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private SurgeryStatus status;

    @Column(name = "surgery_consent", nullable = false)
    private boolean surgeryConsent;

    @Column(name = "anesthesia_consent", nullable = false)
    private boolean anesthesiaConsent;

    @Column(name = "booked_by", nullable = false)
    private UUID bookedBy;

    @Column(name = "booked_at", nullable = false)
    private Instant bookedAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "postponed_at")
    private Instant postponedAt;

    @Column(name = "postponed_by")
    private UUID postponedBy;

    @Column(name = "postpone_reason", length = 300)
    private String postponeReason;

    @Column(name = "rescheduled_to")
    private UUID rescheduledTo;

    @Column(name = "request_key", length = 64)
    private String requestKey;

    @Version
    private long version;

    protected Surgery() {
    }

    public Surgery(UUID hospitalId, UUID admissionId, UUID procedureId, UUID roomId, String surgeon, String anesthetist, Instant startsAt,
                   Instant endsAt, boolean surgeryConsent, boolean anesthesiaConsent, UUID bookedBy, String requestKey) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionId = admissionId;
        this.procedureId = procedureId;
        this.roomId = roomId;
        this.surgeon = surgeon;
        this.anesthetist = anesthetist;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.status = SurgeryStatus.SCHEDULED;
        this.surgeryConsent = surgeryConsent;
        this.anesthesiaConsent = anesthesiaConsent;
        this.bookedBy = bookedBy;
        this.bookedAt = Instant.now();
        this.requestKey = requestKey;
    }

    private void require(SurgeryStatus s, String message) {
        if (status != s) {
            throw new ConflictException("SURGERY_STATE", message);
        }
    }

    public void setConsents(boolean surgery, boolean anesthesia) {
        require(SurgeryStatus.SCHEDULED, "الإقرارات بتتعدل قبل بداية العملية بس.");
        this.surgeryConsent = surgery;
        this.anesthesiaConsent = anesthesia;
    }

    public void start(Instant now) {
        require(SurgeryStatus.SCHEDULED, "العملية دي مش مجدولة.");
        if (!surgeryConsent || !anesthesiaConsent) {
            throw new ConflictException("CONSENT_MISSING", "لازم إقرار موافقة العملية وإقرار التخدير قبل البدء.");
        }
        status = SurgeryStatus.IN_PROGRESS;
        startedAt = now;
    }

    public void finish(Instant now) {
        require(SurgeryStatus.IN_PROGRESS, "العملية لازم تكون شغالة الأول.");
        status = SurgeryStatus.DONE;
        finishedAt = now;
    }

    public void postpone(String reason, UUID by, Instant now) {
        require(SurgeryStatus.SCHEDULED, "التأجيل للعمليات المجدولة بس.");
        status = SurgeryStatus.POSTPONED;
        postponeReason = reason;
        postponedBy = by;
        postponedAt = now;
    }

    public void rescheduledTo(UUID next) {
        this.rescheduledTo = next;
    }

    public UUID getId() { return id; }
    public UUID getAdmissionId() { return admissionId; }
    public UUID getProcedureId() { return procedureId; }
    public UUID getRoomId() { return roomId; }
    public String getSurgeon() { return surgeon; }
    public String getAnesthetist() { return anesthetist; }
    public Instant getStartsAt() { return startsAt; }
    public Instant getEndsAt() { return endsAt; }
    public SurgeryStatus getStatus() { return status; }
    public boolean isSurgeryConsent() { return surgeryConsent; }
    public boolean isAnesthesiaConsent() { return anesthesiaConsent; }
    public UUID getBookedBy() { return bookedBy; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public Instant getPostponedAt() { return postponedAt; }
    public UUID getPostponedBy() { return postponedBy; }
    public String getPostponeReason() { return postponeReason; }
    public UUID getRescheduledTo() { return rescheduledTo; }
}
