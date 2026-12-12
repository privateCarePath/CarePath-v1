package eg.wmsolutions.hospital.common;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.FilterChain;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class LoadSheddingFilterTest {
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void stop() {
        release.countDown();
        pool.shutdownNow();
    }

    /** A request that holds its slot until the test lets it go. */
    private final FilterChain slowWork = (req, res) -> {
        started.countDown();
        try {
            release.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    };

    private static MockHttpServletResponse call(LoadSheddingFilter filter, String uri, FilterChain chain) throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("GET", uri), res, chain);
        return res;
    }

    @Test
    void requestsBeyondCapacityAreTurnedAwayQuicklyWithoutDoingTheWork() throws Exception {
        LoadSheddingFilter filter = new LoadSheddingFilter(new LoadProperties(1, 10, Duration.ofMillis(100)));
        Future<MockHttpServletResponse> first = pool.submit(() -> call(filter, "/api/v1/wards", slowWork));
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();

        boolean[] worked = {false};
        long t = System.nanoTime();
        MockHttpServletResponse second = call(filter, "/api/v1/wards", (req, res) -> worked[0] = true);
        long waitedMs = (System.nanoTime() - t) / 1_000_000;

        assertThat(second.getStatus()).isEqualTo(503);
        assertThat(second.getHeader("Retry-After")).isEqualTo("1");
        assertThat(second.getContentAsString()).contains("\"code\":\"BUSY\"");
        assertThat(worked[0]).isFalse();
        assertThat(waitedMs).isLessThan(2_000);
        assertThat(filter.turnedAway()).isEqualTo(1);

        release.countDown();
        assertThat(first.get(2, TimeUnit.SECONDS).getStatus()).isEqualTo(200);
        assertThat(call(filter, "/api/v1/wards", new MockFilterChain()).getStatus()).isEqualTo(200); // slot given back
    }

    @Test
    void aWaitingRequestGetsTheSlotWhenOneFreesUp() throws Exception {
        LoadSheddingFilter filter = new LoadSheddingFilter(new LoadProperties(1, 10, Duration.ofSeconds(3)));
        pool.submit(() -> call(filter, "/api/v1/wards", slowWork));
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
        Future<MockHttpServletResponse> waiting = pool.submit(() -> call(filter, "/api/v1/wards", new MockFilterChain()));
        Thread.sleep(200);
        release.countDown();
        assertThat(waiting.get(3, TimeUnit.SECONDS).getStatus()).isEqualTo(200);
    }

    @Test
    void whenTheWaitingLineIsFullItAnswersAtOnce() throws Exception {
        LoadSheddingFilter filter = new LoadSheddingFilter(new LoadProperties(1, 0, Duration.ofSeconds(5)));
        pool.submit(() -> call(filter, "/api/v1/wards", slowWork));
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
        long t = System.nanoTime();
        assertThat(call(filter, "/api/v1/wards", new MockFilterChain()).getStatus()).isEqualTo(503);
        assertThat((System.nanoTime() - t) / 1_000_000).isLessThan(1_000);
    }

    @Test
    void healthChecksAndPagesAreNotLimited() throws Exception {
        LoadSheddingFilter filter = new LoadSheddingFilter(new LoadProperties(1, 0, Duration.ZERO));
        pool.submit(() -> call(filter, "/api/v1/wards", slowWork));
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(call(filter, "/actuator/health", new MockFilterChain()).getStatus()).isEqualTo(200);
    }
}
