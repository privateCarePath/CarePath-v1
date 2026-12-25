package com.carepath.web;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import com.carepath.licence.DoctorCheck;
import com.carepath.licence.DoctorReviewService;
import com.carepath.licence.LicenceState;
import com.carepath.security.PlatformAdminPrincipal;
import com.carepath.web.dto.DoctorReviewDetail;
import com.carepath.web.dto.DoctorReviewPage;
import com.carepath.web.dto.LicenceReasonRequest;
import com.carepath.web.dto.VerifyDoctorRequest;

import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The console's Doctors page. {@code id} is a licence request, not a doctor: a decision is on exactly what
 * the operator saw (LIC-9). The answers hold registration numbers, so nothing keeps them.
 */
@RestController
@RequestMapping("/api/v1/platform/doctors")
public class PlatformDoctorController {

    private final DoctorReviewService doctors;

    public PlatformDoctorController(DoctorReviewService doctors) {
        this.doctors = doctors;
    }

    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @GetMapping
    public ResponseEntity<DoctorReviewPage> list(
            @RequestParam(name = "status", defaultValue = "PENDING") LicenceState status,
            @RequestParam(name = "cursor", required = false) String cursor) {
        return noStore(doctors.page(status, cursor));
    }

    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @GetMapping("/{id}")
    public ResponseEntity<DoctorReviewDetail> detail(@PathVariable("id") long id) {
        return noStore(doctors.detail(id));
    }

    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @PostMapping("/{id}/verify")
    public ResponseEntity<DoctorReviewDetail> verify(@PathVariable("id") long id,
                                                     @Valid @RequestBody VerifyDoctorRequest request,
                                                     @AuthenticationPrincipal PlatformAdminPrincipal admin) {
        List<DoctorCheck> made = request.checks() == null ? List.of() : request.checks();
        Set<DoctorCheck> checks = made.stream().filter(Objects::nonNull)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(DoctorCheck.class)));
        doctors.verify(id, checks, admin.platformAdminId());
        return noStore(doctors.detail(id));
    }

    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @PostMapping("/{id}/reject")
    public ResponseEntity<DoctorReviewDetail> reject(@PathVariable("id") long id,
                                                     @Valid @RequestBody LicenceReasonRequest request,
                                                     @AuthenticationPrincipal PlatformAdminPrincipal admin) {
        doctors.reject(id, request.reason(), admin.platformAdminId());
        return noStore(doctors.detail(id));
    }

    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @PostMapping("/{id}/withdraw")
    public ResponseEntity<DoctorReviewDetail> withdraw(@PathVariable("id") long id,
                                                       @Valid @RequestBody LicenceReasonRequest request,
                                                       @AuthenticationPrincipal PlatformAdminPrincipal admin) {
        doctors.withdraw(id, request.reason(), admin.platformAdminId());
        return noStore(doctors.detail(id));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
