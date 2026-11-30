package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

/**
 * The two rules {@link NotificationDispatcher} exists to enforce, tested against
 * the real Spring transaction-synchronization machinery rather than a stand-in
 * for it — the whole point of the class is <em>when</em> the callback runs
 * relative to a commit, and a hand-rolled fake of that would only prove the fake.
 *
 * <p>No database: synchronization is bound and driven directly, which is what
 * {@code AbstractPlatformTransactionManager} does around a real commit and
 * rollback. That keeps this at unit speed under Surefire while still exercising
 * the actual registration and callback path.
 */
class NotificationDispatcherTest {

    private final NotificationDispatcher dispatcher = new NotificationDispatcher();
    private final List<String> sent = new ArrayList<>();

    @AfterEach
    void unbindSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("with a transaction open, nothing is sent until it commits")
    void nothingIsSentBeforeCommit() {
        TransactionSynchronizationManager.initSynchronization();

        dispatcher.afterCommit("a thing that happened", () -> sent.add("sent"));

        assertThat(sent)
                .as("the notification must not go out while the row it describes is uncommitted")
                .isEmpty();

        TransactionSynchronizationUtils.triggerAfterCommit();

        assertThat(sent).containsExactly("sent");
    }

    /**
     * The property neither an inline call nor {@code REQUIRES_NEW} gets on its own:
     * a transaction that rolls back tells nobody. Without it, a guardian can be
     * sent an access code for an OTP row that was never written, and a patient can
     * be invited to review a visit that does not exist.
     */
    @Test
    @DisplayName("a rolled-back transaction sends nothing at all")
    void aRollbackSendsNothing() {
        TransactionSynchronizationManager.initSynchronization();

        dispatcher.afterCommit("a thing that did not happen", () -> sent.add("sent"));

        // afterCompletion with STATUS_ROLLED_BACK, and no afterCommit — exactly
        // what the transaction manager does when a commit fails or is rolled back.
        TransactionSynchronizationUtils.invokeAfterCompletion(
                TransactionSynchronizationManager.getSynchronizations(),
                org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK);

        assertThat(sent).isEmpty();
    }

    @Test
    @DisplayName("with no transaction bound, the notification is sent immediately")
    void withoutATransactionItSendsNow() {
        dispatcher.afterCommit("a thing that already happened", () -> sent.add("sent"));

        assertThat(sent).containsExactly("sent");
    }

    /**
     * Finding #3's core property. A notifier that throws must not surface as a
     * failure of the operation it accompanied: by the time it runs, that operation
     * has committed and cannot be undone, so a throw here would report a state
     * that is not true — and, in the case this was written for, would tell an
     * administrator that a revocation failed when the nurse's access is already
     * gone.
     */
    @Test
    @DisplayName("[finding #3] a throwing notifier does not escape, before or after commit")
    void aThrowingNotifierIsContained() {
        assertThatCode(() -> dispatcher.afterCommit("no transaction", () -> {
            throw new IllegalStateException("SMTP unavailable");
        })).doesNotThrowAnyException();

        TransactionSynchronizationManager.initSynchronization();
        dispatcher.afterCommit("inside a transaction", () -> {
            throw new IllegalStateException("SMTP unavailable");
        });

        assertThatCode(TransactionSynchronizationUtils::triggerAfterCommit)
                .as("an exception escaping afterCommit propagates out of the commit itself, "
                        + "turning a committed operation into a 500 describing a state that is not true")
                .doesNotThrowAnyException();
    }

    /**
     * One failure must not cost the notifications queued beside it. Two callbacks
     * are registered independently, so a provider outage on the first still lets
     * the second be attempted.
     */
    @Test
    @DisplayName("a failing notification does not suppress the ones registered after it")
    void oneFailureDoesNotStopTheRest() {
        TransactionSynchronizationManager.initSynchronization();

        dispatcher.afterCommit("first", () -> {
            throw new IllegalStateException("SMTP unavailable");
        });
        dispatcher.afterCommit("second", () -> sent.add("second"));

        TransactionSynchronizationUtils.triggerAfterCommit();

        assertThat(sent).containsExactly("second");
    }
}
