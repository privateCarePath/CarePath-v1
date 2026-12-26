package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.carepath.repository.RefreshTokenRepository;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

import java.time.ZoneId;
import java.time.ZonedDateTime;

@ExtendWith(OutputCaptureExtension.class)
class CredentialCleanupJobTest {

    private final RefreshTokenRepository repository = mock();
    private final CredentialCleanupJob job = new CredentialCleanupJob(repository);

    private record Counts(long getSessions, long getLinks, long getLockouts) implements RefreshTokenRepository.Purged {
    }

    @Test
    void itLogsOnlyHowManyRowsWent(CapturedOutput output) {
        when(repository.purgeSpent()).thenReturn(new Counts(3, 2, 1));
        job.run();
        assertThat(output.getAll()).contains("sessions=3 links=2 lockouts=1");
    }

    @Test
    void aFailure_isLoggedWithoutItsText_andDoesNotStopTheNextRun(CapturedOutput output) {
        when(repository.purgeSpent()).thenThrow(new QueryTimeoutException("while deleting mona@example.test"))
                .thenReturn(new Counts(7, 0, 0));
        job.run();
        assertThat(output.getAll()).contains("QueryTimeoutException").doesNotContain("mona@example.test");
        job.run();
        assertThat(output.getAll()).contains("sessions=7");
    }

    /** 03:30 in Cairo, also on the nights the clock changes. */
    @Test
    void itRunsOnceEachNight() throws Exception {
        Scheduled when = CredentialCleanupJob.class.getMethod("run").getAnnotation(Scheduled.class);
        assertThat(when.zone()).isEqualTo("Africa/Cairo");
        ZonedDateTime at = ZonedDateTime.of(2027, 1, 1, 0, 0, 0, 0, ZoneId.of(when.zone()));
        for (int night = 0; night < 365; night++) {
            ZonedDateTime next = CronExpression.parse(when.cron()).next(at);
            assertThat(next.toLocalDate()).isEqualTo(at.toLocalDate().plusDays(night == 0 ? 0 : 1));
            assertThat(next.toLocalTime()).hasToString("03:30");
            at = next;
        }
    }
}
