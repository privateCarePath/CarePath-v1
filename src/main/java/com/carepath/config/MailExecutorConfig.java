package com.carepath.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Two threads that look up who asked for a reset link and mail it, after the answer (SER-3). The queue is
 * short on purpose: past it a request is dropped, so a flood can't fill the memory. Not a default
 * candidate, so Spring Boot keeps its own executor for everything else.
 */
@Configuration
public class MailExecutorConfig {

    private static final int THREADS = 2;
    private static final int QUEUE = 100;

    @Bean(defaultCandidate = false)
    public ThreadPoolTaskExecutor mailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("mail-");
        executor.setCorePoolSize(THREADS);
        executor.setMaxPoolSize(THREADS);
        executor.setQueueCapacity(QUEUE);
        // A restart lets the emails already asked for go out.
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        return executor;
    }
}
