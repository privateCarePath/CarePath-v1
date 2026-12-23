package com.carepath.security;

import java.util.List;
import java.util.Objects;

/**
 * The patient-portal principal: the account, and the credential version the token was issued
 * under (POR-7). Not an
 * {@link AuthenticatedUser}: a patient belongs to no facility, so no tenant is bound and
 * tenant-scoped repositories fail closed. What the account may see comes from its active links.
 */
public record PatientPrincipal(Long patientAccountId, int credentialVersion) {

    public static final String ROLE = "PATIENT";

    public PatientPrincipal {
        Objects.requireNonNull(patientAccountId, "patientAccountId");
    }

    public List<String> authorities() {
        return List.of("ROLE_" + ROLE);
    }
}
