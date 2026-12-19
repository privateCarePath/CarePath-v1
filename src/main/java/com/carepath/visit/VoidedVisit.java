package com.carepath.visit;

import java.time.OffsetDateTime;

import com.carepath.domain.TenantScopedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Filter;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.Immutable;
import org.hibernate.generator.EventType;

/**
 * The retirement of one visit (VIS-R9): who voided it, when and why. Append-only
 * like the visit it names, which it never touches. At most one per visit.
 */
@Entity
@Immutable
@Table(name = "voided_visit")
@Filter(name = TenantScopedEntity.FILTER_NAME, condition = TenantScopedEntity.TENANT_FILTER_CONDITION)
public class VoidedVisit extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "visit_id", nullable = false, updatable = false)
    private Long visitId;

    @Column(name = "voided_by", nullable = false, updatable = false)
    private Long voidedBy;

    @Column(name = "reason", nullable = false, updatable = false)
    private String reason;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected VoidedVisit() {
    }

    public VoidedVisit(Long visitId, Long voidedBy, String reason) {
        this.visitId = visitId;
        this.voidedBy = voidedBy;
        this.reason = reason;
    }

    public Long getId() {
        return id;
    }

    public Long getVisitId() {
        return visitId;
    }

    public Long getVoidedBy() {
        return voidedBy;
    }

    public String getReason() {
        return reason;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    @Override
    public String toString() {
        return "VoidedVisit[id=" + id + ", visitId=" + visitId + "]";
    }
}
