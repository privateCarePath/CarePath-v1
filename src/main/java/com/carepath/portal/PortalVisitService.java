package com.carepath.portal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.carepath.audit.AccessLogWriter;
import com.carepath.audit.AuditAction;
import com.carepath.audit.ClinicFile;
import com.carepath.repository.PatientAccountLinkRepository;
import com.carepath.repository.PortalVisitRepository;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.visit.VisitNesting;
import com.carepath.web.dto.PortalCorrection;
import com.carepath.web.dto.PortalVisitResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The patient's own visits, from every clinic linked to their account (POR-9 to POR-12). No tenant
 * is bound: the account's active links are the scope, read again on every request, so a clinic that
 * removed access is gone from the next one. A suspended clinic's visits stay, because the history is
 * the patient's. Each read is logged at the clinics it touched, in the same transaction.
 */
@Service
public class PortalVisitService {

    private static final VisitNesting.Shape<PortalVisitRow> SHAPE = new VisitNesting.Shape<>(
            PortalVisitRow::getId, PortalVisitRow::getAmendsVisitId, row -> utc(row.getCreatedAt()));

    private final PortalVisitRepository visits;
    private final PatientAccountLinkRepository links;
    private final AccessLogWriter accessLog;

    public PortalVisitService(PortalVisitRepository visits, PatientAccountLinkRepository links,
                              AccessLogWriter accessLog) {
        this.visits = visits;
        this.links = links;
        this.accessLog = accessLog;
    }

    /** Every visit, newest first, without notes. One log row per linked file, one with no visits included. */
    @PreAuthorize("hasRole('PATIENT')")
    @Transactional
    public List<PortalVisitResponse> list(long accountId) {
        accessLog.recordPatientAccess(AuditAction.PORTAL_VIEW_HISTORY, accountId, links.findActiveFiles(accountId));
        return VisitNesting.nest(visits.findVisible(accountId), SHAPE, (row, corrections) -> view(row, corrections, false));
    }

    /**
     * One visit with its notes. It is picked from the same nested list, so whatever the list leaves
     * out is a 404 here too; a nested correction is read under its visit, not on its own.
     */
    @PreAuthorize("hasRole('PATIENT')")
    @Transactional
    public PortalVisitResponse visit(long accountId, long visitId) {
        return VisitNesting.nest(visits.findVisible(accountId), SHAPE, Opened::new).stream()
                .filter(opened -> opened.row().getId() == visitId)
                .findFirst()
                .map(opened -> {
                    PortalVisitRow row = opened.row();
                    accessLog.recordPatientAccess(AuditAction.PORTAL_VIEW_VISIT, accountId,
                            List.of(new ClinicFile(row.getFacilityId(), row.getPatientId(), row.getPersonId())));
                    return view(row, opened.corrections(), true);
                })
                .orElseThrow(() -> new DomainException(DomainError.VISIT_NOT_FOUND));
    }

    private record Opened(PortalVisitRow row, List<PortalVisitRow> corrections) {
    }

    private static PortalVisitResponse view(PortalVisitRow v, List<PortalVisitRow> corrections, boolean withNotes) {
        return new PortalVisitResponse(v.getId(), v.getClinic(), v.getDoctorName(), v.getDoctorSpecialty(),
                v.getDepartmentName(), utc(v.getVisitDatetime()), v.getDiagnosis(), v.getNotes() != null,
                withNotes ? v.getNotes() : null, v.getAmendmentReason(), utc(v.getCreatedAt()),
                corrections.stream().map(c -> correction(c, withNotes)).toList());
    }

    private static PortalCorrection correction(PortalVisitRow c, boolean withNotes) {
        return new PortalCorrection(c.getId(), c.getDoctorName(), c.getDoctorSpecialty(), c.getDiagnosis(),
                c.getNotes() != null, withNotes ? c.getNotes() : null, c.getAmendmentReason(), utc(c.getCreatedAt()));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
