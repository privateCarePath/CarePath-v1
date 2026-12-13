package eg.wmsolutions.hospital.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Keeps the server fast when more work arrives than it can do.
 *
 * <p>Without a limit, every request is started at once: they fight over the CPU and the database connections, each one
 * gets slower, browsers give up while the server is still working on their requests, and the server ends up doing less
 * useful work the busier it gets. Here only {@code maxActive} API requests run at a time. A request beyond that waits up
 * to {@code maxWait} for a free slot, in arrival order; if none frees up, or {@code maxQueued} requests are already
 * waiting, it is answered at once with 503 and code {@code BUSY}, before any work is done for it. The app then retries it
 * by itself after a moment, so people see a short delay instead of everything grinding to a halt.
 *
 * <p>Runs first, before sign-in checks, so turning a request away costs almost nothing. Health checks are not limited.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LoadSheddingFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(LoadSheddingFilter.class);
    private static final String BUSY = "{\"code\":\"BUSY\",\"message\":\"السيستم مشغول دلوقتي. هنحاول تاني لوحدنا.\",\"fields\":{}}";

    private final Semaphore slots;
    private final LoadProperties props;
    private final AtomicLong turnedAway = new AtomicLong();
    private final AtomicLong lastReport = new AtomicLong();

    public LoadSheddingFilter(LoadProperties props) {
        this.props = props;
        this.slots = new Semaphore(props.maxActive(), true);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        return !req.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        boolean got;
        if (slots.tryAcquire()) {
            got = true;
        } else if (slots.getQueueLength() >= props.maxQueued()) {
            got = false;
        } else {
            try {
                got = slots.tryAcquire(props.maxWait().toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                got = false;
            }
        }
        if (!got) {
            busy(res);
            return;
        }
        try {
            chain.doFilter(req, res);
        } finally {
            slots.release();
        }
    }

    private void busy(HttpServletResponse res) throws IOException {
        long n = turnedAway.incrementAndGet();
        long now = System.currentTimeMillis();
        long last = lastReport.get();
        if (now - last > 60_000 && lastReport.compareAndSet(last, now)) {
            log.warn("Server busy: turned away {} requests so far (max {} at once, {} waiting). If this happens often, the server needs more CPU.",
                    n, props.maxActive(), props.maxQueued());
        }
        res.setStatus(503);
        res.setHeader("Retry-After", "1");
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding("UTF-8");
        res.getWriter().write(BUSY);
    }

    /** For tests and monitoring. */
    long turnedAway() {
        return turnedAway.get();
    }
}
