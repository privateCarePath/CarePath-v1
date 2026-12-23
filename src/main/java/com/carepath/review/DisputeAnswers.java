package com.carepath.review;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import com.carepath.domain.AppUser;
import com.carepath.domain.StaffType;
import com.carepath.patient.Patient;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.PatientRepository;
import com.carepath.repository.VisitRepository;
import com.carepath.repository.VisitReviewRepository;
import com.carepath.repository.VisitReviewResponseRepository;
import com.carepath.repository.VoidedVisitRepository;
import com.carepath.service.CurrentStaff;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.visit.Visit;
import com.carepath.visit.VisitVersions;
import com.carepath.visit.VoidedVisit;
import com.carepath.web.dto.DisputeAnswerView;
import com.carepath.web.dto.VisitReviewView;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The clinic's answers to reports: a reply, a correction and a void all write the same row (REV-5).
 * Every method runs in the caller's transaction, so an answer stands or falls with its action.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class DisputeAnswers {

    private final VisitReviewRepository reviews;
    private final VisitReviewResponseRepository responses;
    private final VisitRepository visits;
    private final VoidedVisitRepository voids;
    private final PatientRepository patients;
    private final AppUserRepository users;

    public DisputeAnswers(VisitReviewRepository reviews, VisitReviewResponseRepository responses,
                          VisitRepository visits, VoidedVisitRepository voids, PatientRepository patients,
                          AppUserRepository users) {
        this.reviews = reviews;
        this.responses = responses;
        this.visits = visits;
        this.voids = voids;
        this.patients = patients;
        this.users = users;
    }

    /**
     * Answers each report that has no answer yet, on any version of the corrected visit. The answer of a
     * correction that was voided since doesn't count.
     */
    public void onCorrection(Visit original, Visit correction) {
        List<VisitReview> reported = reviews.findByVisitIdIn(VisitVersions.family(visits, original)).stream()
                .filter(review -> review.getState() == ReviewState.DISPUTED)
                .toList();
        List<VisitReviewResponse> answers = responses.findByVisitReviewIdInOrderByCreatedAtAscIdAsc(
                reported.stream().map(VisitReview::getId).toList());
        Set<Long> voided = voids.findByVisitIdIn(answers.stream()
                        .filter(answer -> answer.getKind() == AnswerKind.CORRECTION)
                        .map(VisitReviewResponse::getCorrectionVisitId)
                        .toList()).stream()
                .map(VoidedVisit::getVisitId)
                .collect(Collectors.toSet());
        Set<Long> answered = answers.stream()
                .filter(answer -> answer.getKind() != AnswerKind.CORRECTION
                        || !voided.contains(answer.getCorrectionVisitId()))
                .map(VisitReviewResponse::getVisitReviewId)
                .collect(Collectors.toSet());
        reported.stream()
                .filter(review -> !answered.contains(review.getId()))
                .forEach(review -> add(review, correction.getDoctorId(), StaffType.DOCTOR, AnswerKind.CORRECTION,
                        correction.getAmendmentReason(), correction.getId()));
    }

    /** Answers the voided version's report, if it has one, also when it was answered before. */
    public void onVoid(long visitId, long staffId, String reason) {
        reviews.findByVisitIdAndState(visitId, ReviewState.DISPUTED)
                .ifPresent(review -> add(review, staffId, StaffType.ADMIN, AnswerKind.WITHDRAWAL, reason, null));
    }

    /** Whether the patient reported this version. */
    public boolean isReported(long visitId) {
        return reviews.findByVisitIdAndState(visitId, ReviewState.DISPUTED).isPresent();
    }

    /** REV-6: nobody answers, or withdraws on, a report they made as the patient. */
    public void rejectOwnReport(long patientId) {
        Patient patient = patients.findById(patientId)
                .orElseThrow(() -> new DomainException(DomainError.PATIENT_NOT_FOUND));
        if (Objects.equals(patient.getPersonId(), CurrentStaff.caller().personId())) {
            throw new DomainException(DomainError.OWN_REPORT);
        }
    }

    /** A reply to a report; {@code as} is DOCTOR or ADMIN. */
    public DisputeAnswerView reply(VisitReview report, long staffId, StaffType as, String body) {
        VisitReviewResponse saved = add(report, staffId, as, AnswerKind.REPLY, body, null);
        return view(saved, authors(List.of(saved)));
    }

    /** The reviews of these visit versions with their answers, by the version's id. */
    public Map<Long, VisitReviewView> reviewsOf(List<Long> visitIds) {
        List<VisitReview> found = reviews.findByVisitIdIn(visitIds);
        List<VisitReviewResponse> answers = responses.findByVisitReviewIdInOrderByCreatedAtAscIdAsc(
                found.stream().map(VisitReview::getId).toList());
        Map<Long, String> authors = authors(answers);
        Map<Long, List<DisputeAnswerView>> byReview = answers.stream()
                .collect(Collectors.groupingBy(VisitReviewResponse::getVisitReviewId,
                        Collectors.mapping(answer -> view(answer, authors), Collectors.toList())));
        return found.stream().collect(Collectors.toMap(VisitReview::getVisitId, review -> new VisitReviewView(
                review.getState(), review.getReason(), review.getDetail(), review.getCreatedAt(),
                byReview.getOrDefault(review.getId(), List.of()))));
    }

    private VisitReviewResponse add(VisitReview report, long staffId, StaffType as, AnswerKind kind, String body,
                                    Long correctionVisitId) {
        return responses.saveAndFlush(
                new VisitReviewResponse(report.getId(), staffId, as, kind, body, correctionVisitId));
    }

    /** The names of who wrote these answers, by staff id, in one query. */
    private Map<Long, String> authors(List<VisitReviewResponse> answers) {
        return users.findAllById(
                        answers.stream().map(VisitReviewResponse::getRespondingStaffId).collect(Collectors.toSet()))
                .stream()
                .collect(Collectors.toMap(AppUser::getId, AppUser::getFullName));
    }

    private static DisputeAnswerView view(VisitReviewResponse answer, Map<Long, String> authors) {
        return new DisputeAnswerView(answer.getId(), answer.getKind(), answer.getBody(),
                authors.get(answer.getRespondingStaffId()), answer.getCreatedAt());
    }
}
