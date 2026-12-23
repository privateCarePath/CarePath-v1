package com.carepath.review;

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

/** One answer of the clinic to a report (REV-5). Append-only. */
@Entity
@Immutable
@Table(name = "visit_review_response")
@Filter(name = TenantScopedEntity.FILTER_NAME, condition = TenantScopedEntity.TENANT_FILTER_CONDITION)
public class VisitReviewResponse extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "visit_review_id", nullable = false, updatable = false)
    private Long visitReviewId;

    @Column(name = "responding_staff_id", nullable = false, updatable = false)
    private Long respondingStaffId;

    /** ADMIN or DOCTOR. */
    @Enumerated(EnumType.STRING)
    @Column(name = "responded_as", nullable = false, updatable = false, length = 20)
    private StaffType respondedAs;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 20)
    private AnswerKind kind;

    @Column(name = "body", nullable = false, updatable = false)
    private String body;

    /** The correction that gave this answer; only a CORRECTION has one. */
    @Column(name = "correction_visit_id", updatable = false)
    private Long correctionVisitId;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected VisitReviewResponse() {
    }

    VisitReviewResponse(Long visitReviewId, Long respondingStaffId, StaffType respondedAs, AnswerKind kind,
                        String body, Long correctionVisitId) {
        this.visitReviewId = visitReviewId;
        this.respondingStaffId = respondingStaffId;
        this.respondedAs = respondedAs;
        this.kind = kind;
        this.body = body;
        this.correctionVisitId = correctionVisitId;
    }

    public Long getId() {
        return id;
    }

    public Long getVisitReviewId() {
        return visitReviewId;
    }

    public Long getRespondingStaffId() {
        return respondingStaffId;
    }

    public AnswerKind getKind() {
        return kind;
    }

    public String getBody() {
        return body;
    }

    public Long getCorrectionVisitId() {
        return correctionVisitId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    /** Ids only: an answer's words never reach a log line. */
    @Override
    public String toString() {
        return "VisitReviewResponse[id=" + id + ", visitReviewId=" + visitReviewId + "]";
    }
}
