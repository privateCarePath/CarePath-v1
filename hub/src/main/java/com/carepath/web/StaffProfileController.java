package com.carepath.web;

import com.carepath.service.StaffProfileService;
import com.carepath.web.dto.StaffProfileResponse;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Staff profiles (legacy StaffController minus out-of-scope signup). */
@RestController
@RequestMapping("/api/v1/staff")
public class StaffProfileController {

    private final StaffProfileService staffProfileService;

    public StaffProfileController(StaffProfileService staffProfileService) {
        this.staffProfileService = staffProfileService;
    }

    @PreAuthorize("hasAnyRole('ADMIN','DOCTOR','NURSE','RECEPTIONIST')")
    @GetMapping("/{staffRoleId}/profile")
    public StaffProfileResponse profile(@PathVariable("staffRoleId") long staffRoleId) {
        return staffProfileService.profile(staffRoleId);
    }
}
