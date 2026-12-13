package com.carepath.web.dto;

import com.carepath.domain.AppUser;

/** A staff credential. Legacy shape without {@code role} (D12); never the password hash. */
public record UserProfileResponse(
        Long id,
        Long facilityId,
        String fullName,
        String email,
        String specialty,
        Long departmentId,
        boolean active) {

    public static UserProfileResponse from(AppUser user) {
        return new UserProfileResponse(user.getId(), user.getFacilityId(), user.getFullName(), user.getEmail(),
                user.getSpecialty(), user.getDepartmentId(), user.isActive());
    }

    @Override
    public String toString() {
        return "UserProfileResponse[id=" + id + "]";
    }
}
