package com.carepath.security;

import java.time.Duration;
import java.io.IOException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.TimeoutException;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.cas.LettuceBasedProxyManager;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;

/**
 * A Redis-backed rate limiter shared by every application instance. Each key is
 * a Bucket4j bucket of {@code capacity} tokens refilled <em>intervally</em> (all at
 * once, every {@code window}), which mirrors the legacy fixed window: N hits per
 * window, then denied until the window rolls over. Stored under
 * {@code rl:<bucketName>:<key>}.
 *
 * <p>Callers pass keys that are already safe to store ({@link RateLimitKeys}: HMACs,
 * never a national ID). This class additionally never logs or puts a key in an
 * exception, so nothing derived from one leaves through a failure either.
 *
 * <p><b>When Redis is down</b> only connection and timeout failures are treated as
 * "unavailable" (see {@link #isStoreUnavailable}); a server error reply such as
 * WRONGTYPE, a script error, or any wrapped non-Redis cause is a bug or
 * misconfiguration and propagates in both modes. Resolving the proxy manager (which
 * connects on first use) is inside the guarded block too. Then
 * {@link FailMode#CLOSED} throws {@link RateLimitUnavailableException} (login
 * buckets: better to refuse than to let credential stuffing through unmetered) and
 * {@link FailMode#OPEN} lets the request through and logs a WARN.
 */
public class RedisRateLimiter implements RateLimiter {

    /** What a limiter does when it cannot reach Redis. */
    public enum FailMode {
        /** Refuse: throw {@link RateLimitUnavailableException}. */
        CLOSED,
        /** Allow the request and log a WARN. */
        OPEN
    }

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);

    /** How a failure is treated; see {@link #classify}. */
    enum Failure {
        /** The store cannot be reached or is not ready: the fail mode applies. */
        UNAVAILABLE,
        /** The store refused our credentials: misconfiguration; the fail mode applies, loudly. */
        CREDENTIALS,
        /** Anything else: a bug or corrupt data; propagates. */
        OTHER
    }

    private static final String CREDENTIALS_REJECTED = "Rate-limit store rejected credentials";

    private final Supplier<? extends ProxyManager<String>> proxy;
    private final BooleanSupplier credentialLogGate;
    /** A dead store's fail-open WARN, at most once a minute per bucket (A0 carry). */
    private final OncePerWindow failOpenWarning = new OncePerWindow(Duration.ofMinutes(1));
    private final String bucketName;
    private final FailMode failMode;
    private final BucketConfiguration configuration;

    public RedisRateLimiter(LettuceBasedProxyManager<String> proxy, Duration credentialLogWindow, String bucketName,
                            int capacity, Duration window, FailMode failMode) {
        this(() -> proxy, credentialLogWindow, bucketName, capacity, window, failMode);
    }

    /**
     * @param proxy resolved on every call, inside the guarded block, so a store that is
     *        unreachable at first use maps to the fail mode instead of failing construction
     * @param credentialLogWindow at most one "store rejected credentials" ERROR per window
     *        (A0 carry: no longer a hard-coded 2s; production limiters share the guard's)
     */
    public RedisRateLimiter(Supplier<? extends ProxyManager<String>> proxy, Duration credentialLogWindow,
                            String bucketName, int capacity, Duration window, FailMode failMode) {
        this(proxy, new OncePerWindow(credentialLogWindow)::tryClaim, bucketName, capacity, window, failMode);
    }

    /** As above, sharing the guard's backoff and its once-per-window credential error. */
    public RedisRateLimiter(GuardedProxyManager guard, String bucketName, int capacity, Duration window,
                            FailMode failMode) {
        this(guard, guard::claimCredentialLog, bucketName, capacity, window, failMode);
    }

    private RedisRateLimiter(Supplier<? extends ProxyManager<String>> proxy, BooleanSupplier credentialLogGate,
                             String bucketName, int capacity, Duration window, FailMode failMode) {
        if (bucketName == null || bucketName.isBlank()) {
            throw new IllegalArgumentException("bucketName is required");
        }
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        if (window == null || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("window must be positive");
        }
        this.proxy = proxy;
        this.credentialLogGate = credentialLogGate;
        this.bucketName = bucketName;
        this.failMode = failMode == null ? FailMode.CLOSED : failMode;
        this.configuration = BucketConfiguration.builder()
                .addLimit(Bandwidth.builder().capacity(capacity).refillIntervally(capacity, window).build())
                .build();
    }

    @Override
    public boolean tryConsume(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("key is required");
        }
        try {
            return proxy.get().builder().build("rl:" + bucketName + ":" + key, () -> configuration).tryConsume(1);
        } catch (RuntimeException e) {
            Failure failure = classify(e);
            if (failure == Failure.OTHER) {
                throw e;
            }
            if (failure == Failure.CREDENTIALS) {
                // Misconfiguration: say so loudly, once per backoff window; never the key or password.
                if (credentialLogGate.getAsBoolean()) {
                    log.error(CREDENTIALS_REJECTED);
                }
            }
            if (failMode == FailMode.CLOSED) {
                throw new RateLimitUnavailableException();
            }
            if (failure == Failure.UNAVAILABLE && failOpenWarning.tryClaim()) {
                // Bucket name is a fixed label; the key and the exception detail stay out of the log.
                log.warn("Rate limit store unavailable; failing open for bucket '{}' ({})", bucketName,
                        rootCauseType(e));
            }
            return true;
        }
    }

    /**
     * Classifies {@code failure} by walking its cause chain, deciding on the first
     * recognisable link:
     * <ul>
     *   <li>{@link Failure#UNAVAILABLE}: {@link RedisConnectionException},
     *       {@link RedisCommandTimeoutException}, Bucket4j's {@link TimeoutException}, an
     *       {@link IOException} that is the failure itself or the direct cause of a
     *       {@link RedisException}, a plain {@link RedisException} with no cause (Lettuce's
     *       "not connected, commands rejected"), and server replies LOADING, BUSY, MASTERDOWN;</li>
     *   <li>{@link Failure#CREDENTIALS}: a WRONGPASS or NOAUTH reply, anywhere under a
     *       {@link RedisConnectionException} or on its own;</li>
     *   <li>{@link Failure#OTHER}, stop: any other {@link RedisCommandExecutionException}
     *       (WRONGTYPE, ERR, OOM, READONLY, ...), and any non-Redis wrapper such as
     *       {@code IllegalStateException}. Bucket4j rethrows a deserialisation
     *       {@code IOException} as one, so corrupt stored state is never mistaken for an
     *       unreachable store.</li>
     * </ul>
     * Only transparent wrappers are walked through: {@code CompletionException},
     * {@code ExecutionException}, Spring's {@code BeansException} (bean creation), and
     * a {@link RedisException} that has a cause (Bucket4j wraps unexpected failures in one).
     */
    static Failure classify(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof io.github.bucket4j.BucketExceptions.BucketExecutionException) {
                // CAS retries exhausted under contention: the limiter cannot decide (A0 carry).
                return Failure.UNAVAILABLE;
            }
            if (t instanceof RedisConnectionException) {
                return underConnection(t) ? Failure.CREDENTIALS : Failure.UNAVAILABLE;
            }
            if (t instanceof RedisCommandTimeoutException || t instanceof TimeoutException
                    || t instanceof IOException) {
                return Failure.UNAVAILABLE;
            }
            if (t instanceof RedisCommandExecutionException) {
                return classifyReply(t.getMessage());
            }
            if (t instanceof RedisException) {
                Throwable cause = t.getCause();
                if (cause == null || cause instanceof IOException) {
                    return Failure.UNAVAILABLE;
                }
                continue;
            }
            if (t instanceof CompletionException || t instanceof ExecutionException || t instanceof BeansException) {
                continue;
            }
            return Failure.OTHER;
        }
        return Failure.OTHER;
    }

    /** Whether a WRONGPASS/NOAUTH reply sits anywhere under {@code connectionFailure}. */
    private static boolean underConnection(Throwable connectionFailure) {
        for (Throwable c = connectionFailure.getCause(); c != null; c = c.getCause() == c ? null : c.getCause()) {
            if (c instanceof RedisCommandExecutionException
                    && classifyReply(c.getMessage()) == Failure.CREDENTIALS) {
                return true;
            }
        }
        return false;
    }

    private static Failure classifyReply(String reply) {
        if (reply != null) {
            if (reply.startsWith("WRONGPASS") || reply.startsWith("NOAUTH")) {
                return Failure.CREDENTIALS;
            }
            for (String state : new String[] {"LOADING", "BUSY", "MASTERDOWN"}) {
                if (reply.startsWith(state)) {
                    return Failure.UNAVAILABLE;
                }
            }
        }
        return Failure.OTHER;
    }

    /** A lock-free "at most once per window" gate. */
    static final class OncePerWindow {

        private final long windowNanos;
        private final AtomicLong claimedAt = new AtomicLong();

        OncePerWindow(Duration window) {
            this.windowNanos = window.toNanos();
        }

        boolean tryClaim() {
            long now = System.nanoTime() | 1L;
            long last = claimedAt.get();
            return (last == 0L || now - last >= windowNanos) && claimedAt.compareAndSet(last, now);
        }
    }

    private static String rootCauseType(Throwable failure) {
        Throwable t = failure;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getClass().getSimpleName();
    }
}
