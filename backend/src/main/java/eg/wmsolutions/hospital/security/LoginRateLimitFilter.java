package eg.wmsolutions.hospital.security;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Bucket4j limits per client IP: the auth endpoints and the rest of the API each have their own per-minute budget (see application.yml).
 * In-memory buckets suit one instance; move them to Redis (bucket4j-redis) before running more than one.
 */
@Component
public class LoginRateLimitFilter extends OncePerRequestFilter {
    private final Map<String, Bucket> auth = new ConcurrentHashMap<>();
    private final Map<String, Bucket> api = new ConcurrentHashMap<>();
    private final SecurityProperties props;

    public LoginRateLimitFilter(SecurityProperties props) {
        this.props = props;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        String ip = req.getRemoteAddr();
        boolean isAuth = req.getRequestURI().startsWith("/api/v1/auth/");
        Bucket bucket = isAuth
                ? auth.computeIfAbsent(ip, k -> bucket(props.authRequestsPerMinute()))
                : api.computeIfAbsent(ip, k -> bucket(props.apiRequestsPerMinute()));
        if (bucket.tryConsume(1)) {
            chain.doFilter(req, res);
            return;
        }
        res.setStatus(429);
        res.setHeader("Retry-After", "60");
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding("UTF-8");
        res.getWriter().write("{\"code\":\"RATE_LIMITED\",\"message\":\"محاولات كتير. استنى دقيقة وجرّب تاني.\",\"fields\":{}}");
    }

    private static Bucket bucket(long perMinute) {
        return Bucket.builder()
                .addLimit(Bandwidth.builder().capacity(perMinute).refillGreedy(perMinute, Duration.ofMinutes(1)).build())
                .build();
    }
}
