package com.carepath.security;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.lettuce.core.RedisConnectionException;

/**
 * Resolves the Redis-backed proxy manager (which connects on first use) with a
 * failure backoff, so a blackholed Redis cannot queue callers behind serialized
 * connect attempts that each cost the connect timeout.
 *
 * <p>Once resolved, the proxy manager is cached. After a failed resolve that looks
 * like the store (unreachable, or rejecting our credentials) no attempt is made for
 * {@code backoff}: every caller gets a {@link RedisConnectionException} at once and the
 * limiter applies the bucket's fail mode. After the window, exactly one caller
 * retries ({@code tryLock}); concurrent callers still fail fast. A failure that is
 * not about the store (a bug or misconfiguration) is rethrown as is and starts no
 * backoff, so it is never hidden.
 */
public class GuardedProxyManager implements Supplier<ProxyManager<String>> {

    private final Supplier<? extends ProxyManager<String>> delegate;
    private final long backoffNanos;
    private final LongSupplier nanoClock;
    private final ReentrantLock attempt = new ReentrantLock();
    private final AtomicLong retryAfter = new AtomicLong();
    private final RedisRateLimiter.OncePerWindow credentialLog;
    private volatile ProxyManager<String> resolved;

    public GuardedProxyManager(Supplier<? extends ProxyManager<String>> delegate, Duration backoff) {
        this(delegate, backoff, System::nanoTime);
    }

    GuardedProxyManager(Supplier<? extends ProxyManager<String>> delegate, Duration backoff, LongSupplier nanoClock) {
        this.delegate = delegate;
        this.backoffNanos = backoff.toNanos();
        this.nanoClock = nanoClock;
        this.credentialLog = new RedisRateLimiter.OncePerWindow(backoff);
    }

    @Override
    public ProxyManager<String> get() {
        ProxyManager<String> cached = resolved;
        if (cached != null) {
            return cached;
        }
        if (backingOff()) {
            throw new RedisConnectionException("Rate-limit store connect is backing off");
        }
        if (!attempt.tryLock()) {
            throw new RedisConnectionException("Rate-limit store connect is already in progress");
        }
        try {
            if (resolved != null) {
                return resolved;
            }
            // A caller that read retryAfter==0 before another thread's attempt failed can win the
            // lock after that failure; re-check so the backoff window is honoured (one attempt only).
            if (backingOff()) {
                throw new RedisConnectionException("Rate-limit store connect is backing off");
            }
            try {
                ProxyManager<String> created = delegate.get();
                resolved = created;
                retryAfter.set(0L);
                return created;
            } catch (RuntimeException e) {
                if (RedisRateLimiter.classify(e) != RedisRateLimiter.Failure.OTHER) {
                    retryAfter.set(nanoClock.getAsLong() + backoffNanos | 1L);
                }
                throw e;
            }
        } finally {
            attempt.unlock();
        }
    }

    private boolean backingOff() {
        long until = retryAfter.get();
        long now = nanoClock.getAsLong();
        return until != 0L && now - until < 0;
    }

    /** At most once per backoff window: whether the caller should log the credential error. */
    boolean claimCredentialLog() {
        return credentialLog.tryClaim();
    }
}
