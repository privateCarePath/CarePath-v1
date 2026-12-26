package com.carepath.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;

import com.carepath.support.IntegrationTest;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

/** Exercises the AOP path: a real proxied bean whose @SchedulerLock method is called twice in a row. */
@Import(ScheduledLockProxyIT.Config.class)
class ScheduledLockProxyIT extends IntegrationTest {

    /** Name matches the rule (SimpleName.method). The huge fixedDelay keeps the scheduler from firing it. */
    static class ProbeJob {
        private final AtomicInteger runs = new AtomicInteger();

        public int runs() {
            return runs.get();
        }

        @Scheduled(fixedDelay = Long.MAX_VALUE, initialDelay = Long.MAX_VALUE)
        @SchedulerLock(name = "ProbeJob.run", lockAtLeastFor = "PT2S", lockAtMostFor = "PT30S")
        public void run() {
            runs.incrementAndGet();
        }
    }

    @TestConfiguration
    static class Config {
        @Bean
        ProbeJob probeJob() {
            return new ProbeJob();
        }
    }

    @Autowired
    private ProbeJob job;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void secondCallInsideLockAtLeastForIsSkipped() {
        job.run();
        job.run();

        assertThat(job.runs()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from shedlock where name = 'ProbeJob.run'", Integer.class)).isEqualTo(1);
        // Held for lockAtLeastFor by the database's clock, so another instance skips it too.
        assertThat(jdbcTemplate.queryForObject(
                "select lock_until > now() from shedlock where name = 'ProbeJob.run'",
                Boolean.class)).isTrue();
    }
}
