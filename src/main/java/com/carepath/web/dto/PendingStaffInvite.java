package com.carepath.web.dto;

import java.time.OffsetDateTime;

/**
 * One PENDING grant: an invite not yet accepted (D11). Replaces legacy
 * {@code PendingStaffRequestResponse}, whose signup-queue fields (masked national
 * ID, ID document, doctor credential, conflict flag) have nothing to show in the
 * Beta. {@link #toString()} leaves out the email.
 */
public record PendingStaffInvite(
        Long staffRoleId,
        Long personId,
        String staffType,
        String fullName,
        String email,
        String specialty,
        String jobTitle,
        OffsetDateTime invitedAt) {

    @Override
    public String toString() {
        return "PendingStaffInvite[staffRoleId=" + staffRoleId + ", staffType=" + staffType + "]";
    }
}
