package com.carepath.service;

import com.carepath.domain.Person;

/**
 * Outbound staff email. A1 sends one message: a revoked grant (legacy name
 * "rejected": with no approve/reject queue in the Beta, REJECTED means revoked,
 * D11), and an invite (D14).
 */
public interface EmailNotifier {

    /**
     * Delivers an invite link. There is no provider in the Beta (D14): the link is
     * handed over by the admin, and the stub logs ids only.
     */
    void sendInvite(long userId, long facilityId, String inviteUrl);

    void notifyStaffRoleRejected(Person person, Long clinicId, String reason);
}
