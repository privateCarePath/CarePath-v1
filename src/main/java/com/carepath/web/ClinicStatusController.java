package com.carepath.web;

import com.carepath.service.ClinicStatusService;
import com.carepath.web.dto.ClinicStatusResponse;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/v1/clinic/status}: the staff app shows a PENDING clinic's owner the
 * waiting banner and the Team screen only. Any staff member of the clinic may ask; a
 * PENDING clinic answers its admins only ({@code PendingClinicSetup}).
 */
@RestController
public class ClinicStatusController {

    private final ClinicStatusService clinicStatus;

    public ClinicStatusController(ClinicStatusService clinicStatus) {
        this.clinicStatus = clinicStatus;
    }

    @PreAuthorize("hasAnyRole('ADMIN','DOCTOR','NURSE','RECEPTIONIST')")
    @GetMapping("/api/v1/clinic/status")
    public ResponseEntity<ClinicStatusResponse> status() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(clinicStatus.status());
    }
}
