package com.carepath.review;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.carepath.domain.AppUser;
import com.carepath.domain.StaffType;
import com.carepath.repository.AppUserRepository;
import com.carepath.repository.VisitRepository;
import com.carepath.repository.VisitReviewRepository;
import com.carepath.repository.VisitReviewResponseRepository;
import com.carepath.service.CurrentStaff;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.visit.Visit;
import com.carepath.visit.VisitVersions;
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
    private final AppUserRepository users;

    public DisputeAnswers(VisitReviewRepository reviews, VisitReviewResponseRepository responses,
                          VisitRepository visits, AppUserRepository users) {
        this.reviews = reviews;
        this.responses = responses;
        this.visits = visits;
        this.users = users;
    }

    /**
     * Answers each report that has no answer yet, on any version of the corrected visit. The answer of a
     * correction that was voided since doesn't count.
     */
    public void onCorrection(Visit original, Visit correction) {
        reviews.findWaiting(VisitVersions.family(visits, original))
                .forEach(review -> add(review, correction.getDoctorId(), StaffType.DOCTOR, AnswerKind.CORRECTION,
                        correction.getAmendmentReason(), correction.getId()));
    }

    /** Answers the voided version's report, if it has one, also when it was answered before. */
    public void onVoid(long visitId, long staffId, String reason) {
        reviews.findReport(visitId)
                .ifPresent(review -> add(review, staffId, StaffType.ADMIN, AnswerKind.WITHDRAWAL, reason, null));
    }

    /** The patient's report on this version, if they made one. */
    public Optional<VisitReview> reportOn(long visitId) {
        return reviews.findReport(visitId);
    }

    /**
     * REV-6: nobody answers, or withdraws on, a visit they reported as the patient, also of a linked file
     * (EMG-14), and also after that link is undone.
     */
    public void rejectOwnReport(Collection<Long> visitIds) {
        if (reviews.existsReportBy(CurrentStaff.caller().personId(), visitIds)) {
            throw new DomainException(DomainError.OWN_REPORT);
        }
    }

    /** A reply to a report; {@code as} is DOCTOR or ADMIN. */
    public DisputeAnswerView reply(VisitReview report, long staffId, StaffType as, String body) {
        VisitReviewResponse saved = add(report, staffId, as, AnswerKind.REPLY, body, null);
        return view(saved, authors(List.of(saved)));
    }

    /**
     * The reviews of these visit versions with their answers, by the version's id: the patient's own, or
     * else the last report of someone the file was linked to by mistake, marked as such.
     */
    public Map<Long, VisitReviewView> reviewsOf(List<Long> visitIds) {
        Set<Long> current = reviews.findCurrentIds(visitIds);
        Comparator<VisitReview> ownLast = Comparator
                .comparing((VisitReview review) -> current.contains(review.getId()))
                .thenComparing(VisitReview::getId);
        Collection<VisitReview> shown = reviews.findByVisitIdIn(visitIds).stream()
                .filter(review -> current.contains(review.getId()) || review.getState() == ReviewState.DISPUTED)
                .collect(Collectors.toMap(VisitReview::getVisitId, Function.identity(), BinaryOperator.maxBy(ownLast)))
                .values();
        Map<Long, List<DisputeAnswerView>> answers = answersTo(shown);
        return shown.stream().collect(Collectors.toMap(VisitReview::getVisitId, review -> new VisitReviewView(
                review.getState(), review.getReason(), review.getDetail(), review.getCreatedAt(),
                answers.getOrDefault(review.getId(), List.of()), !current.contains(review.getId()))));
    }

    /** The answers to each of these reviews, oldest first, by the review's id; none for one without. */
    public Map<Long, List<DisputeAnswerView>> answersTo(Collection<VisitReview> found) {
        List<VisitReviewResponse> answers = responses.findByVisitReviewIdInOrderByCreatedAtAscIdAsc(
                found.stream().map(VisitReview::getId).toList());
        Map<Long, String> authors = authors(answers);
        return answers.stream()
                .collect(Collectors.groupingBy(VisitReviewResponse::getVisitReviewId,
                        Collectors.mapping(answer -> view(answer, authors), Collectors.toList())));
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
