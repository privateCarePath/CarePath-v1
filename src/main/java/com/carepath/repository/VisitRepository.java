package com.carepath.repository;

import java.util.Collection;
import java.util.List;

import com.carepath.visit.Visit;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Visits of the bound clinic. Tenant-scoped: another clinic's visit is not found
 * (a 404, never a 403). There is no update or delete: the rows are append-only.
 */
public interface VisitRepository extends TenantScopedRepository<Visit, Long> {

    /**
     * The visits and corrections in these files of one patient, newest first, leaving out voided ones (VIS-R10) unless the
     * patient reported them (REV-8).
     */
    @Query("select v from Visit v where v.patientId in :patientIds "
            + "and (not exists (select 1 from VoidedVisit w where w.visitId = v.id) "
            + "or exists (select 1 from VisitReview r where r.visitId = v.id "
            + "and r.state = com.carepath.review.ReviewState.DISPUTED)) "
            + "order by v.visitDatetime desc, v.id desc")
    List<Visit> findVisitHistory(@Param("patientIds") Collection<Long> patientIds);

    /** The corrections that target any of these visits (one level of a correction chain). */
    List<Visit> findByAmendsVisitIdIn(Collection<Long> visitIds);
}
