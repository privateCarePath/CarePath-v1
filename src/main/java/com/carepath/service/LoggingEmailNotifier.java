package com.carepath.service;

import com.carepath.domain.Person;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The stub notifier: logs that an email would be sent, by id only. No address,
 * name or reason reaches the log.
 */
@Component
public class LoggingEmailNotifier implements EmailNotifier {

    private static final Logger log = LoggerFactory.getLogger(LoggingEmailNotifier.class);

    @Override
    public void sendInvite(long userId, long facilityId, String inviteUrl) {
        log.info("Would email an invite to user #{} for clinic #{}", userId, facilityId);
    }

    @Override
    public void sendPasswordLink(long userId, long facilityId, String url) {
        log.info("Would email a password link to user #{} for clinic #{}", userId, facilityId);
    }

    @Override
    public void notifyStaffRoleRejected(Person person, Long clinicId, String reason) {
        log.info("Would email a staff-revocation notice to person #{} for clinic #{}", person.getId(), clinicId);
    }
}
