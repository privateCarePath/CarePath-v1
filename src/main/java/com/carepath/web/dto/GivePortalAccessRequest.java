package com.carepath.web.dto;

import com.carepath.patient.PatientInput;
import com.carepath.portal.AccountChoice;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * {@code POST /api/v1/patients/{id}/portal-access}: the number on the card, in a body so it
 * reaches no access log, and the patient's answer once an existing account was shown.
 */
public record GivePortalAccessRequest(@NotBlank @Size(max = 20) String nationalId, AccountChoice accountChoice) {

    public GivePortalAccessRequest {
        nationalId = PatientInput.number(nationalId);
    }

    @Override
    public String toString() {
        return "GivePortalAccessRequest[nationalId=[REDACTED], accountChoice=" + accountChoice + "]";
    }
}
