package com.carepath.web;

import java.util.List;

import jakarta.validation.Valid;

import com.carepath.review.VisitDisputeService;
import com.carepath.visit.VisitService;
import com.carepath.web.dto.AmendVisitRequest;
import com.carepath.web.dto.AnswerDisputeRequest;
import com.carepath.web.dto.DisputeAnswerView;
import com.carepath.web.dto.RecordVisitRequest;
import com.carepath.web.dto.VisitResponse;
import com.carepath.web.dto.VoidVisitRequest;
import com.carepath.web.dto.VoidedVisitResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Visit routes. Authorization is on the {@link VisitService} methods and restated
 * here so the rule is visible where the route is declared; the two must agree.
 *
 * <p>There are deliberately no PUT, PATCH or DELETE routes: visits are
 * append-only. A correction is {@code POST .../amend} (a new row); retiring a
 * wrong entry is {@code POST .../void}.
 */
@RestController
@RequestMapping("/api/v1")
public class VisitController {

    private final VisitService visitService;

    private final VisitDisputeService disputeService;

    public VisitController(VisitService visitService, VisitDisputeService disputeService) {
        this.visitService = visitService;
        this.disputeService = disputeService;
    }

    /** Records a visit for a patient of the caller's clinic. */
    @PreAuthorize("hasRole('DOCTOR')")
    @PostMapping("/patients/{patientId}/visits")
    public ResponseEntity<VisitResponse> record(@PathVariable("patientId") long patientId,
                                                @Valid @RequestBody RecordVisitRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(visitService.create(patientId, request));
    }

    /**
     * A patient's visits, newest first, corrections nested, voided ones left out unless the patient
     * reported them. Audited.
     */
    @PreAuthorize("hasRole('DOCTOR')")
    @GetMapping("/patients/{patientId}/visits")
    public List<VisitResponse> history(@PathVariable("patientId") long patientId) {
        return visitService.history(patientId);
    }

    /**
     * Corrects a visit. This does not change the visit at {id}: it creates a new
     * visit row carrying amends_visit_id = {id} and the reason, and returns 201.
     */
    @PreAuthorize("hasRole('DOCTOR')")
    @PostMapping("/visits/{id}/amend")
    public ResponseEntity<VisitResponse> amend(@PathVariable("id") long id,
                                               @Valid @RequestBody AmendVisitRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(visitService.amend(id, request));
    }

    /** Voids a visit: retires it without deleting it. Needs a reason. */
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/visits/{id}/void")
    public VoidedVisitResponse voidVisit(@PathVariable("id") long id, @Valid @RequestBody VoidVisitRequest request) {
        return visitService.voidVisit(id, request);
    }

    /** Replies to the patient's report of a visit; the patient reads the reply. */
    @PreAuthorize("hasAnyRole('DOCTOR','ADMIN')")
    @PostMapping("/visits/{id}/dispute/responses")
    public ResponseEntity<DisputeAnswerView> reply(@PathVariable("id") long id,
                                                   @Valid @RequestBody AnswerDisputeRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(disputeService.reply(id, request));
    }

    /** Withdraws the visit the patient reported: voids every version of it, once, with one reason. */
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/visits/{id}/dispute/withdraw")
    public ResponseEntity<Void> withdraw(@PathVariable("id") long id, @Valid @RequestBody VoidVisitRequest request) {
        visitService.withdraw(id, request);
        return ResponseEntity.noContent().build();
    }
}
