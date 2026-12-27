package com.carepath.allergy;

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

/** What ended one entry: who, when and why, and the line that replaced it if it was corrected (ALG-4, ALG-5). */
@Entity
@Immutable
@Table(name = "allergy_entry_end")
@Filter(name = TenantScopedEntity.FILTER_NAME, condition = TenantScopedEntity.TENANT_FILTER_CONDITION)
public class AllergyEntryEnd extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "entry_id", nullable = false, updatable = false)
    private Long entryId;

    @Column(name = "ended_by", nullable = false, updatable = false)
    private Long endedBy;

    @Column(name = "reason", nullable = false, updatable = false, length = 1000)
    private String reason;

    /** Null for a removal. */
    @Column(name = "replaced_by", updatable = false)
    private Long replacedBy;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected AllergyEntryEnd() {
    }

    public AllergyEntryEnd(long entryId, long endedBy, String reason, Long replacedBy) {
        this.entryId = entryId;
        this.endedBy = endedBy;
        this.reason = reason;
        this.replacedBy = replacedBy;
    }

    public Long getId() {
        return id;
    }

    public Long getEntryId() {
        return entryId;
    }

    public Long getEndedBy() {
        return endedBy;
    }

    public String getReason() {
        return reason;
    }

    public Long getReplacedBy() {
        return replacedBy;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    @Override
    public String toString() {
        return "AllergyEntryEnd[id=" + id + ", entryId=" + entryId + "]";
    }
}
