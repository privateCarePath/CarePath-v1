package com.carepath.web;

import java.time.LocalDate;
import java.util.List;

import com.carepath.portal.PdfLanguage;
import com.carepath.portal.PortalAccessLogService;
import com.carepath.portal.PortalAllergyService;
import com.carepath.portal.PortalHistoryService;
import com.carepath.portal.PortalProfileService;
import com.carepath.portal.PortalReviewService;
import com.carepath.portal.PortalVisitService;
import com.carepath.security.PatientPrincipal;
import com.carepath.web.dto.DisputeVisitRequest;
import com.carepath.web.dto.PortalAccessLogPage;
import com.carepath.web.dto.PortalAllergiesResponse;
import com.carepath.web.dto.PortalProfileResponse;
import com.carepath.web.dto.PortalReview;
import com.carepath.web.dto.PortalVisitResponse;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in patient's own pages. The account always comes from the token, never from the request. */
@RestController
@RequestMapping("/api/v1/portal")
public class PortalController {

    private final PortalProfileService profile;
    private final PortalVisitService visits;
    private final PortalHistoryService histories;
    private final PortalReviewService reviews;
    private final PortalAccessLogService accessLog;
    private final PortalAllergyService allergies;

    public PortalController(PortalProfileService profile, PortalVisitService visits, PortalHistoryService histories,
                            PortalReviewService reviews, PortalAccessLogService accessLog,
                            PortalAllergyService allergies) {
        this.profile = profile;
        this.visits = visits;
        this.histories = histories;
        this.reviews = reviews;
        this.accessLog = accessLog;
        this.allergies = allergies;
    }

    @GetMapping("/me")
    @PreAuthorize("hasRole('PATIENT')")
    public PortalProfileResponse me(@AuthenticationPrincipal PatientPrincipal patient) {
        return profile.me(patient.patientAccountId());
    }

    /** Newest first, without notes. */
    @GetMapping("/visits")
    @PreAuthorize("hasRole('PATIENT')")
    public List<PortalVisitResponse> visits(@AuthenticationPrincipal PatientPrincipal patient) {
        return visits.list(patient.patientAccountId());
    }

    /** All of it as one file, in Arabic unless asked otherwise. */
    @GetMapping(value = "/history.pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize("hasRole('PATIENT')")
    public ResponseEntity<byte[]> historyPdf(@AuthenticationPrincipal PatientPrincipal patient,
                                             @RequestParam(name = "lang", defaultValue = "AR") PdfLanguage language) {
        byte[] file = histories.pdf(patient.patientAccountId(), language);
        String name = "carepath-visits-" + LocalDate.now(PortalHistoryService.CAIRO) + ".pdf";
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(name).build().toString())
                .body(file);
    }

    /**
     * One visit with its notes. Someone else's visit, a hidden one and a voided one are all the same 404,
     * unless the patient reported the voided one: that comes back as withdrawn, without its clinical text.
     */
    @GetMapping("/visits/{id}")
    @PreAuthorize("hasRole('PATIENT')")
    public PortalVisitResponse visit(@AuthenticationPrincipal PatientPrincipal patient, @PathVariable("id") long id) {
        return visits.visit(patient.patientAccountId(), id);
    }

    /** The patient says the visit is right. Once per version of a visit. */
    @PostMapping("/visits/{id}/confirm")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('PATIENT')")
    public PortalReview confirm(@AuthenticationPrincipal PatientPrincipal patient, @PathVariable("id") long id) {
        return reviews.confirm(patient.patientAccountId(), id);
    }

    /** The patient reports the visit as wrong. Once per version of a visit. */
    @PostMapping("/visits/{id}/dispute")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('PATIENT')")
    public PortalReview dispute(@AuthenticationPrincipal PatientPrincipal patient, @PathVariable("id") long id,
                                @Valid @RequestBody DisputeVisitRequest request) {
        return reviews.dispute(patient.patientAccountId(), id, request);
    }

    /** What each linked clinic has written about their allergies. */
    @GetMapping("/allergies")
    @PreAuthorize("hasRole('PATIENT')")
    public List<PortalAllergiesResponse> allergies(@AuthenticationPrincipal PatientPrincipal patient) {
        return allergies.list(patient.patientAccountId());
    }

    /** When clinic staff opened or changed the patient's record, newest first. */
    @GetMapping("/access-log")
    @PreAuthorize("hasRole('PATIENT')")
    public PortalAccessLogPage accessLog(@AuthenticationPrincipal PatientPrincipal patient,
                                         @RequestParam(name = "cursor", required = false) String cursor,
                                         @RequestParam(name = "size", required = false) Integer size) {
        return accessLog.page(patient.patientAccountId(), cursor, size);
    }
}
