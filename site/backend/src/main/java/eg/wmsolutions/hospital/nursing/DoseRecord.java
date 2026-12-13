package eg.wmsolutions.hospital.nursing;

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

/** What happened to one dose: given, or not given with a reason. Never deleted; a mistake is voided. */
@Entity
@Table(name = "dose_records")
public class DoseRecord extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "prescription_id", nullable = false)
    private UUID prescriptionId;

    @Column(name = "admission_id", nullable = false)
    private UUID admissionId;

    @Column(name = "scheduled_at", nullable = false)
    private Instant scheduledAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private DoseStatus status;

    @Column(length = 300)
    private String reason;

    @Column(name = "recorded_by", nullable = false)
    private UUID recordedBy;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @Column(name = "voided_by")
    private UUID voidedBy;

    @Column(name = "voided_at")
    private Instant voidedAt;

    @Column(name = "void_reason", length = 300)
    private String voidReason;

    @Version
    private long version;

    protected DoseRecord() {
    }

    public DoseRecord(UUID hospitalId, UUID prescriptionId, UUID admissionId, Instant scheduledAt, DoseStatus status, String reason,
                      UUID recordedBy) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.prescriptionId = prescriptionId;
        this.admissionId = admissionId;
        this.scheduledAt = scheduledAt;
        this.status = status;
        this.reason = reason;
        this.recordedBy = recordedBy;
        this.recordedAt = Instant.now();
    }

    public void voidBy(UUID by, Instant now, String why) {
        if (status == DoseStatus.VOIDED) {
            throw new ConflictException("DOSE_VOIDED", "التسجيل ده اتلغى قبل كده.");
        }
        if (!by.equals(recordedBy) || recordedAt.plus(DoseSchedule.WINDOW).isBefore(now)) {
            throw new ConflictException("VOID_NOT_ALLOWED", "التصحيح متاح للي سجّل الجرعة بس، وفي خلال ساعة. بعد كده بلّغ رئيسة التمريض.");
        }
        status = DoseStatus.VOIDED;
        voidedBy = by;
        voidedAt = now;
        voidReason = why;
    }

    public UUID getId() { return id; }
    public UUID getPrescriptionId() { return prescriptionId; }
    public Instant getScheduledAt() { return scheduledAt; }
    public DoseStatus getStatus() { return status; }
    public String getReason() { return reason; }
    public UUID getRecordedBy() { return recordedBy; }
    public Instant getRecordedAt() { return recordedAt; }
}
