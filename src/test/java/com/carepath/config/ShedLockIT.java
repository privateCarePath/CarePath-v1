package com.carepath.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.carepath.support.IntegrationTest;

import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The JDBC lock provider against the real Postgres: two overlapping runs, one winner. */
class ShedLockIT extends IntegrationTest {

    @Autowired
    private LockProvider lockProvider;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void onlyOneOfTwoConcurrentRunsExecutes() throws Exception {
        // Two executors, as two application instances would hold, over the same provider.
        LockingTaskExecutor first = new DefaultLockingTaskExecutor(lockProvider);
        LockingTaskExecutor second = new DefaultLockingTaskExecutor(lockProvider);
        AtomicInteger executions = new AtomicInteger();
        CountDownLatch winnerStarted = new CountDownLatch(1);
        CountDownLatch releaseWinner = new CountDownLatch(1);
        Runnable task = () -> {
            executions.incrementAndGet();
            winnerStarted.countDown();
            try {
                releaseWinner.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        LockConfiguration config = new LockConfiguration(
                Instant.now(), "a0-probe", Duration.ofSeconds(30), Duration.ZERO);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> winner = pool.submit(() -> first.executeWithLock(task, config));
            assertThat(winnerStarted.await(10, TimeUnit.SECONDS)).isTrue();
            // The winner is inside the task and holds the lock; the loser must return without running it.
            Future<?> loser = pool.submit(() -> second.executeWithLock(task, config));
            loser.get(10, TimeUnit.SECONDS);
            assertThat(winner.isDone()).as("winner still holding the lock").isFalse();
            releaseWinner.countDown();
            winner.get(10, TimeUnit.SECONDS);
        } finally {
            releaseWinner.countDown();
            pool.shutdownNow();
        }

        assertThat(executions.get()).isEqualTo(1);
        Integer rows = jdbcTemplate.queryForObject(
                "select count(*) from shedlock where name = 'a0-probe'", Integer.class);
        assertThat(rows).isEqualTo(1);
    }
}
