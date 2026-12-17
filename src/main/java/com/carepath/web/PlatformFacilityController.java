package com.carepath.web;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.validation.Valid;

import com.carepath.domain.Facility;
import com.carepath.domain.FacilityVerificationStatus;
import com.carepath.security.PlatformAdminPrincipal;
import com.carepath.service.FirstAdminStatus;
import com.carepath.service.PlatformAdminService;
import com.carepath.service.VerificationCheck;
import com.carepath.web.dto.FacilityDetail;
import com.carepath.web.dto.FacilityReviewSummary;
import com.carepath.web.dto.InviteLinkResponse;
import com.carepath.web.dto.OnboardFacilityRequest;
import com.carepath.web.dto.OnboardFacilityResponse;
import com.carepath.web.dto.RejectFacilityRequest;
import com.carepath.web.dto.SuspendFacilityRequest;
import com.carepath.web.dto.VerifyFacilityRequest;

import org.springframework.dao.DataIntegrityViolationException;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The platform console's facility routes. All PLATFORM_ADMIN, on the platform
 * chain, with no tenant bound. Platform login (STF-R12) arrives in A2.
 */
@RestController
@RequestMapping("/api/v1/platform/facilities")
public class PlatformFacilityController {

    private final PlatformAdminService platformAdminService;

    public PlatformFacilityController(PlatformAdminService platformAdminService) {
        this.platformAdminService = platformAdminService;
    }

    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @GetMapping
    public List<FacilityReviewSummary> list(
            @RequestParam(name = "status", required = false) FacilityVerificationStatus status) {
        List<Facility> facilities = platformAdminService.listFacilities(status);
        Map<Long, FirstAdminStatus> firstAdmins = platformAdminService.firstAdminStatuses(
                facilities.stream().map(Facility::getId).toList());
        return facilities.stream()
                .map(f -> FacilityReviewSummary.from(f, firstAdmins.getOrDefault(f.getId(), FirstAdminStatus.NONE)))
                .toList();
    }

    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @PostMapping
    public ResponseEntity<OnboardFacilityResponse> onboard(@Valid @RequestBody OnboardFacilityRequest request,
                                                           @AuthenticationPrincipal PlatformAdminPrincipal admin) {
        PlatformAdminService.Onboarded onboarded;
        try {
            onboarded = platformAdminService.onboard(request, admin.platformAdminId());
        } catch (DataIntegrityViolationException clash) {
            // Two operators adding one licence at once: the V8 index refused the second
            // after its check passed. Name the holder now that the first has committed.
            platformAdminService.requireLicenceFree(request.licenseNumber());
            throw clash;
        }
        var facility = onboarded.facility();
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(new OnboardFacilityResponse(facility.getId(), facility.getVerificationStatus(),
                        onboarded.invite().inviteUrl(), onboarded.invite().expiresAt()));
    }

    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @GetMapping("/{id}")
    public FacilityDetail detail(@PathVariable("id") long facilityId) {
        return platformAdminService.detail(facilityId);
    }

    /** A new link for the first admin; shown once, like the onboarding one (D14). */
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @PostMapping("/{id}/first-admin/invite")
    public ResponseEntity<InviteLinkResponse> reinviteFirstAdmin(@PathVariable("id") long facilityId,
                                                                 @AuthenticationPrincipal PlatformAdminPrincipal admin) {
        var invite = platformAdminService.reinviteFirstAdmin(facilityId, admin.platformAdminId());
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(new InviteLinkResponse(invite.inviteUrl(), invite.expiresAt()));
    }

    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @PostMapping("/{id}/verify")
    public FacilityReviewSummary verify(@PathVariable("id") long facilityId,
                                        @Valid @RequestBody(required = false) VerifyFacilityRequest request,
                                        @AuthenticationPrincipal PlatformAdminPrincipal admin) {
        Set<VerificationCheck> checks = request == null || request.checks() == null ? Set.of()
                : request.checks().stream().filter(Objects::nonNull)
                        .collect(Collectors.toCollection(() -> EnumSet.noneOf(VerificationCheck.class)));
        return FacilityReviewSummary.from(platformAdminService.verify(facilityId, checks, admin.platformAdminId()));
    }

    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @PostMapping("/{id}/reject")
    public FacilityReviewSummary reject(@PathVariable("id") long facilityId,
                                        @Valid @RequestBody RejectFacilityRequest request,
                                        @AuthenticationPrincipal PlatformAdminPrincipal admin) {
        return FacilityReviewSummary.from(platformAdminService.reject(facilityId, request.reason(),
                admin.platformAdminId()));
    }

    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @PostMapping("/{id}/suspend")
    public FacilityReviewSummary suspend(@PathVariable("id") long facilityId,
                                         @Valid @RequestBody SuspendFacilityRequest request,
                                         @AuthenticationPrincipal PlatformAdminPrincipal admin) {
        return FacilityReviewSummary.from(platformAdminService.suspend(facilityId, request.reason(),
                admin.platformAdminId()));
    }
}
