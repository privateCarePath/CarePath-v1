package com.carepath.web;

import java.util.List;

import com.carepath.portal.PortalProfileService;
import com.carepath.portal.PortalVisitService;
import com.carepath.security.PatientPrincipal;
import com.carepath.web.dto.PortalProfileResponse;
import com.carepath.web.dto.PortalVisitResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in patient's own pages. The account always comes from the token, never from the request. */
@RestController
@RequestMapping("/api/v1/portal")
public class PortalController {

    private final PortalProfileService profile;
    private final PortalVisitService visits;

    public PortalController(PortalProfileService profile, PortalVisitService visits) {
        this.profile = profile;
        this.visits = visits;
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

    /** One visit with its notes. Someone else's visit, a voided one and a hidden one are all the same 404. */
    @GetMapping("/visits/{id}")
    @PreAuthorize("hasRole('PATIENT')")
    public PortalVisitResponse visit(@AuthenticationPrincipal PatientPrincipal patient, @PathVariable("id") long id) {
        return visits.visit(patient.patientAccountId(), id);
    }
}
