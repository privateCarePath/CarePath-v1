package eg.wmsolutions.hospital.clinical;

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

/** A doctor's order for one test or procedure. Each step records who did it and when; nothing is overwritten silently. */
@Entity
@Table(name = "clinical_orders")
public class ClinicalOrder extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_id", nullable = false)
    private UUID admissionId;

    @Column(name = "patient_id", nullable = false)
    private UUID patientId;

    @Column(name = "service_id", nullable = false)
    private UUID serviceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ServiceCategory category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private OrderPriority priority;

    /** STAT 3, URGENT 2, ROUTINE 1: worklists sort by this (the enum names do not sort in clinical order). */
    @Column(name = "priority_rank", nullable = false)
    private int priorityRank;

    @Column(length = 500)
    private String note;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private OrderStatus status;

    @Column(name = "ordered_by", nullable = false)
    private UUID orderedBy;

    @Column(name = "ordered_at", nullable = false)
    private Instant orderedAt;

    @Column(name = "collected_by")
    private UUID collectedBy;

    @Column(name = "collected_at")
    private Instant collectedAt;

    @Column(name = "resulted_by")
    private UUID resultedBy;

    @Column(name = "resulted_at")
    private Instant resultedAt;

    @Column(name = "approved_by")
    private UUID approvedBy;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "cancelled_by")
    private UUID cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancel_reason", length = 500)
    private String cancelReason;

    @Column(name = "acknowledged_by")
    private UUID acknowledgedBy;

    @Column(name = "acknowledged_at")
    private Instant acknowledgedAt;

    @Column(nullable = false)
    private boolean critical;

    @Column(name = "result_comment", length = 4000)
    private String resultComment;

    @Column(name = "request_key", length = 64)
    private String requestKey;

    @Version
    private long version;

    protected ClinicalOrder() {
    }

    public ClinicalOrder(UUID hospitalId, UUID admissionId, UUID patientId, ServiceItem service, OrderPriority priority, String note,
                         UUID orderedBy, String requestKey) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionId = admissionId;
        this.patientId = patientId;
        this.serviceId = service.getId();
        this.category = service.getCategory();
        this.priority = priority;
        this.priorityRank = switch (priority) {
            case STAT -> 3;
            case URGENT -> 2;
            case ROUTINE -> 1;
        };
        this.note = note;
        this.status = OrderStatus.ORDERED;
        this.orderedBy = orderedBy;
        this.orderedAt = Instant.now();
        this.requestKey = requestKey;
    }

    private void require(OrderStatus expected, String message) {
        if (status != expected) {
            throw new ConflictException("ORDER_STATE", message);
        }
    }

    public void collect(UUID by, Instant now) {
        require(OrderStatus.ORDERED, "الطلب ده اتسجل استلامه قبل كده أو اتلغى.");
        status = OrderStatus.COLLECTED;
        collectedBy = by;
        collectedAt = now;
    }

    /** Enter or correct results before approval. */
    public void enterResults(UUID by, Instant now, String comment, boolean isCritical) {
        if (status != OrderStatus.COLLECTED && status != OrderStatus.RESULTED) {
            throw new ConflictException("ORDER_STATE", "لازم العينة تتستلم الأول، والنتيجة المعتمدة متتعدلش.");
        }
        status = OrderStatus.RESULTED;
        resultedBy = by;
        resultedAt = now;
        resultComment = comment;
        critical = isCritical;
    }

    public void approve(UUID by, Instant now) {
        require(OrderStatus.RESULTED, "مفيش نتيجة مستنية اعتماد في الطلب ده.");
        status = OrderStatus.FINAL;
        approvedBy = by;
        approvedAt = now;
    }

    public void cancel(UUID by, Instant now, String reason) {
        require(OrderStatus.ORDERED, "الطلب ده اتستلمت عينته، مينفعش يتلغى من هنا. كلّم المعمل.");
        status = OrderStatus.CANCELLED;
        cancelledBy = by;
        cancelledAt = now;
        cancelReason = reason;
    }

    public void acknowledge(UUID by, Instant now) {
        require(OrderStatus.FINAL, "النتيجة لسه مش معتمدة.");
        if (acknowledgedAt == null) {
            acknowledgedBy = by;
            acknowledgedAt = now;
        }
    }

    public UUID getId() { return id; }
    public UUID getAdmissionId() { return admissionId; }
    public UUID getPatientId() { return patientId; }
    public UUID getServiceId() { return serviceId; }
    public ServiceCategory getCategory() { return category; }
    public OrderPriority getPriority() { return priority; }
    public String getNote() { return note; }
    public OrderStatus getStatus() { return status; }
    public UUID getOrderedBy() { return orderedBy; }
    public Instant getOrderedAt() { return orderedAt; }
    public Instant getCollectedAt() { return collectedAt; }
    public UUID getResultedBy() { return resultedBy; }
    public Instant getResultedAt() { return resultedAt; }
    public UUID getApprovedBy() { return approvedBy; }
    public Instant getApprovedAt() { return approvedAt; }
    public String getCancelReason() { return cancelReason; }
    public Instant getAcknowledgedAt() { return acknowledgedAt; }
    public boolean isCritical() { return critical; }
    public String getResultComment() { return resultComment; }
}
