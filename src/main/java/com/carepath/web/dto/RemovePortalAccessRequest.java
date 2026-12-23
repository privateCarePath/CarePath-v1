package com.carepath.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** {@code POST /api/v1/patients/{id}/portal-access/unlink} (ADMIN): why the access is removed. */
public record RemovePortalAccessRequest(@NotBlank @Size(max = 500) String reason) {

    @Override
    public String toString() {
        return "RemovePortalAccessRequest[]";
    }
}
