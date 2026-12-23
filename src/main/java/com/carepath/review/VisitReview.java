package com.carepath.review;

import java.time.OffsetDateTime;

import com.carepath.domain.TenantScopedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Filter;
import org.hibernate.annotations.Immutable;

/**
 * A patient's review of one visit version, as the clinic reads it. The clinic never writes one: the
 * portal inserts them (see {@code PortalReviewRepository}). Append-only.
 */
@Entity
@Immutable
@Table(name = "visit_review")
@Filter(name = TenantScopedEntity.FILTER_NAME, condition = TenantScopedEntity.TENANT_FILTER_CONDITION)
public class VisitReview extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "visit_id", nullable = false, updatable = false)
    private Long visitId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, updatable = false, length = 20)
    private ReviewState state;

    @Enumerated(EnumType.STRING)
    @Column(name = "dispute_reason", updatable = false, length = 40)
    private DisputeReason reason;

    @Column(name = "dispute_detail", updatable = false)
    private String detail;

    /** The portal account that wrote it: the patient, whichever file the visit is read from later. */
    @Column(name = "created_by_account_id", nullable = false, updatable = false)
    private Long createdByAccountId;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected VisitReview() {
    }

    public Long getId() {
        return id;
    }

    public Long getVisitId() {
        return visitId;
    }

    public ReviewState getState() {
        return state;
    }

    public DisputeReason getReason() {
        return reason;
    }

    public String getDetail() {
        return detail;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    /** Ids only: the patient's words never reach a log line. */
    @Override
    public String toString() {
        return "VisitReview[id=" + id + ", visitId=" + visitId + "]";
    }
}
