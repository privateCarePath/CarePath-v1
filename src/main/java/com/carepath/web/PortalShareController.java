package com.carepath.web;

import java.util.List;

import com.carepath.security.PatientPrincipal;
import com.carepath.share.OnlyWhenSharing;
import com.carepath.share.PatientShareService;
import com.carepath.share.RecordShareConsentService;
import com.carepath.web.dto.AgreeRecordShareRequest;
import com.carepath.web.dto.OpenRecordShareRequest;
import com.carepath.web.dto.PortalRecordShareResponse;
import com.carepath.web.dto.RecordShareOfferResponse;
import com.carepath.web.dto.RefuseRecordShareRequest;

import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The patient's side of sharing their record (D32). The code's token comes in the body, never in the address, and the
 * account always from the session.
 */
@RestController
@OnlyWhenSharing
@RequestMapping("/api/v1/portal/record-shares")
public class PortalShareController {

    private final RecordShareConsentService consent;
    private final PatientShareService shares;

    public PortalShareController(RecordShareConsentService consent, PatientShareService shares) {
        this.consent = consent;
        this.shares = shares;
    }

    /** Who asks. A POST because of the token; it changes nothing. */
    @PostMapping("/open")
    @PreAuthorize("hasRole('PATIENT')")
    public ResponseEntity<RecordShareOfferResponse> open(@AuthenticationPrincipal PatientPrincipal patient,
                                                         @Valid @RequestBody OpenRecordShareRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(consent.open(patient, request.token(), request.language()));
    }

    @PostMapping("/agree")
    @PreAuthorize("hasRole('PATIENT')")
    public ResponseEntity<PortalRecordShareResponse> agree(@AuthenticationPrincipal PatientPrincipal patient,
                                                           @Valid @RequestBody AgreeRecordShareRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(consent.agree(patient, request));
    }

    @PostMapping("/refuse")
    @PreAuthorize("hasRole('PATIENT')")
    public ResponseEntity<Void> refuse(@AuthenticationPrincipal PatientPrincipal patient,
                                       @Valid @RequestBody RefuseRecordShareRequest request) {
        consent.refuse(patient, request.token());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    /** The open ones first, then the ended ones. */
    @GetMapping
    @PreAuthorize("hasRole('PATIENT')")
    public ResponseEntity<List<PortalRecordShareResponse>> list(@AuthenticationPrincipal PatientPrincipal patient) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(shares.list(patient.patientAccountId()));
    }

    /** Works at once, also for one that had already ended. Someone else's is a 404. */
    @PostMapping("/{id}/stop")
    @PreAuthorize("hasRole('PATIENT')")
    public ResponseEntity<Void> stop(@AuthenticationPrincipal PatientPrincipal patient, @PathVariable("id") long id) {
        shares.stop(patient.patientAccountId(), id);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
