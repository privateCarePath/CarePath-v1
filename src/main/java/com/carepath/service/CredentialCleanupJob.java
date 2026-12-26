package com.carepath.service;

import com.carepath.repository.RefreshTokenRepository;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes spent sign-in rows each night (REL-9): ended sessions, used and replaced links, old counts of wrong
 * passwords. They hold no patient data and nobody reads them.
 */
@Component
public class CredentialCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(CredentialCleanupJob.class);

    private final RefreshTokenRepository tokens;

    public CredentialCleanupJob(RefreshTokenRepository tokens) {
        this.tokens = tokens;
    }

    /** A failure is only logged, by its type: what is left goes the next night. */
    @Scheduled(cron = "0 30 3 * * *", zone = "Africa/Cairo")
    @SchedulerLock(name = "CredentialCleanupJob.run")
    public void run() {
        try {
            RefreshTokenRepository.Purged purged = tokens.purgeSpent();
            log.info("Spent sign-in rows deleted: sessions={} links={} lockouts={}", purged.getSessions(),
                    purged.getLinks(), purged.getLockouts());
        } catch (RuntimeException failed) {
            log.error("Spent sign-in rows were not deleted: {}", failed.getClass().getName());
        }
    }
}
