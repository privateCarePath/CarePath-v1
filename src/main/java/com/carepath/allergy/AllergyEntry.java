package com.carepath.allergy;

import java.time.OffsetDateTime;

import com.carepath.domain.StaffType;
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
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.Immutable;
import org.hibernate.generator.EventType;

/**
 * One line about a patient's allergies: an allergy, or that they say they have none. Append-only (ALG-4):
 * what ends it is an {@link AllergyEntryEnd}.
 */
@Entity
@Immutable
@Table(name = "allergy_entry")
@Filter(name = TenantScopedEntity.FILTER_NAME, condition = TenantScopedEntity.TENANT_FILTER_CONDITION)
public class AllergyEntry extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private Long patientId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 10)
    private AllergyKind kind;

    @Column(name = "substance", updatable = false, length = 200)
    private String substance;

    @Column(name = "reaction", updatable = false, length = 500)
    private String reaction;

    @Column(name = "recorded_by", nullable = false, updatable = false)
    private Long recordedBy;

    /** The job they wrote it in, as it was then. */
    @Enumerated(EnumType.STRING)
    @Column(name = "recorded_as", nullable = false, updatable = false, length = 20)
    private StaffType recordedAs;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected AllergyEntry() {
    }

    public AllergyEntry(long patientId, AllergyKind kind, String substance, String reaction, long recordedBy,
                        StaffType recordedAs) {
        this.patientId = patientId;
        this.kind = kind;
        this.substance = substance;
        this.reaction = reaction;
        this.recordedBy = recordedBy;
        this.recordedAs = recordedAs;
    }

    public Long getId() {
        return id;
    }

    public Long getPatientId() {
        return patientId;
    }

    public AllergyKind getKind() {
        return kind;
    }

    public String getSubstance() {
        return substance;
    }

    public String getReaction() {
        return reaction;
    }

    public Long getRecordedBy() {
        return recordedBy;
    }

    public StaffType getRecordedAs() {
        return recordedAs;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    /** Ids only: what the patient is allergic to never reaches a log. */
    @Override
    public String toString() {
        return "AllergyEntry[id=" + id + ", patientId=" + patientId + "]";
    }
}
