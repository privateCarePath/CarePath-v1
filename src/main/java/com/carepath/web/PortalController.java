package com.carepath.web;

import com.carepath.portal.PortalProfileService;
import com.carepath.security.PatientPrincipal;
import com.carepath.web.dto.PortalProfileResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in patient's own pages. The account always comes from the token, never from the request. */
@RestController
@RequestMapping("/api/v1/portal")
public class PortalController {

    private final PortalProfileService profile;

    public PortalController(PortalProfileService profile) {
        this.profile = profile;
    }

    @GetMapping("/me")
    @PreAuthorize("hasRole('PATIENT')")
    public PortalProfileResponse me(@AuthenticationPrincipal PatientPrincipal patient) {
        return profile.me(patient.patientAccountId());
    }
}
