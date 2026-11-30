package com.carepath.service;

import com.carepath.domain.Person;

/**
 * Outbound staff email. A1 sends one message: a revoked grant (legacy name
 * "rejected": with no approve/reject queue in the Beta, REJECTED means revoked,
 * D11). The invite email arrives with A2.
 */
public interface EmailNotifier {

    void notifyStaffRoleRejected(Person person, Long clinicId, String reason);
}
