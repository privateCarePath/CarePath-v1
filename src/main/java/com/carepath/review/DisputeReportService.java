package com.carepath.review;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.carepath.audit.AccessLogWriter;
import com.carepath.audit.AuditAction;
import com.carepath.domain.AppUser;
import com.carepath.patient.Patient;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.PatientRepository;
import com.carepath.repository.VisitRepository;
import com.carepath.repository.VisitReviewRepository;
import com.carepath.repository.VoidedVisitRepository;
import com.carepath.service.CurrentStaff;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.KeysetCursor;
import com.carepath.visit.Visit;
import com.carepath.visit.VoidedVisit;
import com.carepath.web.dto.DisputeAnswerView;
import com.carepath.web.dto.DisputeCount;
import com.carepath.web.dto.DisputePage;
import com.carepath.web.dto.DisputeReport;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The administrator's list of the patients' reports, without clinical text (REV-11, REV-12). */
@Service
public class DisputeReportService {

    static final int DEFAULT_SIZE = 25;
    static final int MAX_SIZE = 100;

    private final VisitReviewRepository reviews;
    private final VisitRepository visits;
    private final VoidedVisitRepository voids;
    private final PatientRepository patients;
    private final AppUserRepository users;
    private final DisputeAnswers answers;
    private final AccessLogWriter accessLog;

    public DisputeReportService(VisitReviewRepository reviews, VisitRepository visits, VoidedVisitRepository voids,
                                PatientRepository patients, AppUserRepository users, DisputeAnswers answers,
                                AccessLogWriter accessLog) {
        this.reviews = reviews;
        this.visits = visits;
        this.voids = voids;
        this.patients = patients;
        this.users = users;
        this.answers = answers;
        this.accessLog = accessLog;
    }

    /** A page of reports, newest first. Not read-only: it writes one audit row per patient shown. */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public DisputePage page(boolean unanswered, String cursorToken, Integer size) {
        CurrentStaff.clinicId();
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (pageSize < 1 || pageSize > MAX_SIZE) {
            throw new DomainException(DomainError.INVALID_PAGINATION);
        }
        KeysetCursor after = KeysetCursor.decode(cursorToken);
        if (after == null) {
            after = KeysetCursor.START;
        }
        Pageable limit = PageRequest.of(0, pageSize + 1);
        List<VisitReview> found = unanswered
                ? reviews.findUnansweredAfter(after.at(), after.id(), limit)
                : reviews.findReportsAfter(after.at(), after.id(), limit);
        if (found.size() <= pageSize) {
            return new DisputePage(reports(found), null);
        }
        List<VisitReview> shown = found.subList(0, pageSize);
        VisitReview last = shown.getLast();
        return new DisputePage(reports(shown), new KeysetCursor(last.getCreatedAt(), last.getId()).encode());
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public DisputeCount count() {
        CurrentStaff.clinicId();
        return new DisputeCount(reviews.countUnanswered());
    }

    private List<DisputeReport> reports(List<VisitReview> shown) {
        List<Long> visitIds = shown.stream().map(VisitReview::getVisitId).toList();
        Map<Long, Visit> versions = byId(visits.findAllById(visitIds), Visit::getId);
        Map<Long, Patient> files = mainFiles(
                versions.values().stream().map(Visit::getPatientId).collect(Collectors.toSet()));
        Map<Long, AppUser> doctors = byId(users.findAllById(
                versions.values().stream().map(Visit::getDoctorId).collect(Collectors.toSet())), AppUser::getId);
        Map<Long, VoidedVisit> withdrawn = byId(voids.findByVisitIdIn(visitIds), VoidedVisit::getVisitId);
        Set<Long> open = reviews.findUnansweredIds(visitIds);
        Set<Long> current = reviews.findCurrentIds(visitIds);
        Map<Long, List<DisputeAnswerView>> given = answers.answersTo(shown);
        accessLog.recordStaffAccess(AuditAction.DISPUTE_LIST_VIEWED,
                files.values().stream().map(Patient::getId).collect(Collectors.toSet()));
        return shown.stream().map(review -> {
            Visit visit = versions.get(review.getVisitId());
            VoidedVisit voided = withdrawn.get(visit.getId());
            return new DisputeReport(review.getId(), visit.getId(), files.get(visit.getPatientId()).getFileNo(),
                    visit.getVisitDatetime(), visit.getAmendsVisitId() == null ? null : visit.getCreatedAt(),
                    doctors.get(visit.getDoctorId()).getFullName(), review.getReason(), review.getDetail(),
                    review.getCreatedAt(), !open.contains(review.getId()),
                    voided == null ? null : voided.getCreatedAt(), given.getOrDefault(review.getId(), List.of()),
                    !current.contains(review.getId()));
        }).toList();
    }

    /** The file a doctor opens for each of these: a linked one's main file, or itself (EMG-15). */
    private Map<Long, Patient> mainFiles(Set<Long> patientIds) {
        Map<Long, Patient> own = byId(patients.findAllById(patientIds), Patient::getId);
        Map<Long, Patient> main = byId(patients.findAllById(own.values().stream().map(Patient::getMainPatientId)
                .filter(Objects::nonNull).collect(Collectors.toSet())), Patient::getId);
        own.replaceAll((id, file) -> file.getMainPatientId() == null ? file : main.get(file.getMainPatientId()));
        return own;
    }

    private static <T> Map<Long, T> byId(Collection<T> rows, Function<T, Long> id) {
        return rows.stream().collect(Collectors.toMap(id, Function.identity()));
    }
}
