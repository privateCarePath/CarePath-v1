package com.carepath.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Sends a notification after the surrounding transaction commits, and never lets
 * a failed send undo or misreport the action it accompanies (STF-R7).
 *
 * <ul>
 *   <li>Inside a transaction: queued until commit; a rollback sends nothing.</li>
 *   <li>Outside one: sent immediately.</li>
 *   <li>A throwing notifier is logged and contained. The action is already
 *       committed, so reporting it as failed would describe a state that is not
 *       true (a revoke that "failed" while the access is already gone).</li>
 * </ul>
 *
 * <p>The log line carries the description (ids only, by convention) and the
 * exception type, never the exception message, which may quote an address.
 */
@Component
public class NotificationDispatcher {

    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);

    public void afterCommit(String description, Runnable notification) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            send(description, notification);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                send(description, notification);
            }
        });
    }

    private static void send(String description, Runnable notification) {
        try {
            notification.run();
        } catch (RuntimeException e) {
            log.warn("Notification not delivered: {} ({}). The action it accompanies is committed and unaffected.",
                    description, e.getClass().getName());
        }
    }
}
