package com.carepath.share;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.carepath.allergy.AllergyPicture;
import com.carepath.audit.AccessLogWriter;
import com.carepath.audit.AuditAction;
import com.carepath.config.RateLimitConfig;
import com.carepath.portal.PortalAllergyRow;
import com.carepath.portal.PortalAnswerRow;
import com.carepath.portal.PortalReviewRow;
import com.carepath.repository.SharedRecordRepository;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.CarePathSecurityProperties.RateLimit.Bucket;
import com.carepath.security.RateLimiter;
import com.carepath.security.RedisRateLimiter.FailMode;
import com.carepath.service.CurrentStaff;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.visit.VisitNesting;
import com.carepath.web.dto.PortalAnswer;
import com.carepath.web.dto.SharedRecordResponse;
import com.carepath.web.dto.SharedRecordResponse.Allergies;
import com.carepath.web.dto.SharedRecordResponse.Clinic;
import com.carepath.web.dto.SharedRecordResponse.Correction;
import com.carepath.web.dto.SharedRecordResponse.Line;
import com.carepath.web.dto.SharedRecordResponse.Report;
import com.carepath.web.dto.SharedRecordResponse.Visit;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The only place where staff read what another clinic wrote (D32). Whether the share is open is asked of the database in
 * every query, and nothing is cached. Each reading is a line on the patient's file in the doctor's clinic, in
 * the same transaction: a reading that can't be logged doesn't happen (SHR-11).
 */
@Service
public class SharedRecordService {

    private static final VisitNesting.Shape<SharedVisitRow> SHAPE = new VisitNesting.Shape<>(
            SharedVisitRow::getId, SharedVisitRow::getAmendsVisitId, row -> utc(row.getCreatedAt()));

    private final SharedRecordRepository shared;
    private final AccessLogWriter accessLog;
    private final RateLimiter limiter;
    private final TransactionTemplate snapshot;

    public SharedRecordService(SharedRecordRepository shared, AccessLogWriter accessLog, RateLimitConfig rateLimits,
                               CarePathSecurityProperties properties, PlatformTransactionManager transactionManager) {
        this.shared = shared;
        this.accessLog = accessLog;
        Bucket bucket = properties.getRateLimit().getRecordShareReadUser();
        // Open: with Redis down, a doctor still reads what the patient in front of them agreed to.
        this.limiter = rateLimits.limiter("record-share-read-user", bucket.getCapacity(), bucket.getWindow(),
                FailMode.OPEN);
        this.snapshot = new TransactionTemplate(transactionManager);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** All of it, notes included. One snapshot: a share that was stopped before it began gives a 404. */
    @PreAuthorize("hasRole('DOCTOR')")
    public SharedRecordResponse read(long patientId) {
        if (!limiter.tryConsume("user:" + CurrentStaff.caller().userId())) {
            throw new DomainException(DomainError.RATE_LIMITED);
        }
        return snapshot.execute(tx -> {
            long clinicId = CurrentStaff.clinicId();
            long doctorId = CurrentStaff.caller().userId();
            Instant until = shared.findOpenUntil(patientId, clinicId, doctorId)
                    .orElseThrow(() -> new DomainException(DomainError.RECORD_SHARE_NOT_FOUND));
            accessLog.recordStaffAccess(AuditAction.VIEW_SHARED_RECORD, List.of(patientId));
            return new SharedRecordResponse(utc(until), clinics(patientId, clinicId, doctorId));
        });
    }

    private List<Clinic> clinics(long patientId, long clinicId, long doctorId) {
        Map<Long, Report> reports = reports(patientId, clinicId, doctorId);
        Map<Long, List<SharedVisitRow>> visits = shared.findVisits(patientId, clinicId, doctorId).stream()
                .collect(Collectors.groupingBy(SharedVisitRow::getFacilityId));
        // Each shared clinic has at least one row here, so one that wrote nothing is still there.
        return shared.findAllergies(patientId, clinicId, doctorId).stream()
                .collect(Collectors.groupingBy(PortalAllergyRow::getFacilityId)).values().stream()
                .sorted(Comparator.comparing((List<PortalAllergyRow> rows) -> rows.getFirst().getClinic())
                        .thenComparing(rows -> rows.getFirst().getFacilityId()))
                .map(rows -> new Clinic(rows.getFirst().getClinic(), allergies(rows),
                        VisitNesting.nest(visits.getOrDefault(rows.getFirst().getFacilityId(), List.of()), SHAPE,
                                (visit, corrections) -> visit(visit, corrections, reports))))
                .toList();
    }

    private static Allergies allergies(List<PortalAllergyRow> rows) {
        AllergyPicture<PortalAllergyRow> picture = AllergyPicture.of(
                rows.stream().filter(row -> row.getId() != null).toList(), PortalAllergyRow.SHAPE);
        return new Allergies(picture.state(), picture.allergies().stream()
                .map(row -> new Line(row.getSubstance(), row.getReaction(), utc(row.getRecordedAt()))).toList(),
                picture.noneKnown() == null ? null : utc(picture.noneKnown().getRecordedAt()));
    }

    /** Each reported version's report, by the version's id. */
    private Map<Long, Report> reports(long patientId, long clinicId, long doctorId) {
        Map<Long, List<PortalAnswer>> answers = shared.findAnswers(patientId, clinicId, doctorId).stream()
                .collect(Collectors.groupingBy(PortalAnswerRow::getVisitId, Collectors.mapping(
                        n -> new PortalAnswer(n.getKind(), n.getBody(), utc(n.getCreatedAt())), Collectors.toList())));
        Function<PortalReviewRow, Report> report = r -> new Report(r.getReason(), r.getDetail(), utc(r.getReviewedAt()),
                answers.getOrDefault(r.getVisitId(), List.of()));
        return shared.findReports(patientId, clinicId, doctorId).stream()
                .collect(Collectors.toMap(PortalReviewRow::getVisitId, report));
    }

    private static Visit visit(SharedVisitRow v, List<SharedVisitRow> corrections, Map<Long, Report> reports) {
        return new Visit(v.getDoctorName(), v.getDoctorSpecialty(), v.getDepartmentName(), utc(v.getVisitDatetime()),
                v.getDiagnosis(), v.getNotes(), v.getAmendmentReason(), utc(v.getCreatedAt()),
                corrections.stream().map(c -> new Correction(c.getDoctorName(), c.getDoctorSpecialty(), c.getDiagnosis(),
                        c.getNotes(), c.getAmendmentReason(), utc(c.getCreatedAt()), reports.get(c.getId()))).toList(),
                reports.get(v.getId()));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
