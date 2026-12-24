package com.carepath.web;

import java.util.List;

import jakarta.validation.Valid;

import com.carepath.service.ClinicStaffService;
import com.carepath.service.StaffMemberService;
import com.carepath.service.UserService;
import com.carepath.web.dto.FormerStaffEntry;
import com.carepath.web.dto.InviteAgainRequest;
import com.carepath.web.dto.InviteResponse;
import com.carepath.web.dto.InviteLinkResponse;
import com.carepath.web.dto.StaffMemberResponse;
import com.carepath.web.dto.PendingStaffInvite;
import com.carepath.web.dto.RevokeStaffRequest;
import com.carepath.web.dto.StaffRosterEntry;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A clinic admin's staff routes. Tenant from the principal. Approve/reject are not ported (D11); cancel is new (A2). */
@RestController
@RequestMapping("/api/v1/clinic/staff")
public class ClinicStaffController {

    private final ClinicStaffService clinicStaffService;
    private final StaffMemberService staffMembers;
    private final UserService users;

    public ClinicStaffController(ClinicStaffService clinicStaffService, StaffMemberService staffMembers,
                                 UserService users) {
        this.clinicStaffService = clinicStaffService;
        this.staffMembers = staffMembers;
        this.users = users;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping
    public List<StaffRosterEntry> roster() {
        return clinicStaffService.roster();
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/pending")
    public List<PendingStaffInvite> pending() {
        return clinicStaffService.pending();
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/{roleId}/revoke")
    public ResponseEntity<Void> revoke(@PathVariable("roleId") long roleId,
                                       @Valid @RequestBody RevokeStaffRequest request) {
        clinicStaffService.revoke(roleId, request.reason());
        return ResponseEntity.noContent().build();
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/people/{personId}")
    public StaffMemberResponse person(@PathVariable("personId") long personId) {
        return staffMembers.person(personId);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/former")
    public List<FormerStaffEntry> former() {
        return clinicStaffService.former();
    }

    /** Someone from the former list comes back, with the roles chosen now. */
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/people/{personId}/invite")
    public ResponseEntity<InviteResponse> inviteAgain(@PathVariable("personId") long personId,
                                                      @Valid @RequestBody InviteAgainRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(users.inviteAgain(personId, request));
    }

    /** A link with which they set a new password, shown once. */
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/people/{personId}/password-link")
    public ResponseEntity<InviteLinkResponse> passwordLink(@PathVariable("personId") long personId) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(staffMembers.passwordLink(personId));
    }

    /** Removes a person from the clinic in one step: every role and their open invite, or nothing. */
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/people/{personId}/remove")
    public ResponseEntity<Void> removePerson(@PathVariable("personId") long personId,
                                             @Valid @RequestBody RevokeStaffRequest request) {
        clinicStaffService.removePerson(personId, request.reason());
        return ResponseEntity.noContent().build();
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/{roleId}/cancel")
    public ResponseEntity<Void> cancel(@PathVariable("roleId") long roleId) {
        clinicStaffService.cancel(roleId);
        return ResponseEntity.noContent().build();
    }
}
