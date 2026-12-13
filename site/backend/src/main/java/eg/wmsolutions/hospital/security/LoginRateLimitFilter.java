package eg.wmsolutions.hospital.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Request limits that work for a hospital where every member of staff shares one public IP address:
 * <ul>
 *   <li>login attempts: per IP (guessing passwords is also stopped per account by the lockout);</li>
 *   <li>signed-in requests: per session (each person has their own allowance);</li>
 *   <li>everything else (CSRF token, refresh, anonymous calls): per IP.</li>
 * </ul>
 * Counters live in a size-capped cache that forgets idle keys, so made-up cookies can't grow memory without bound.
 */
@Component
public class LoginRateLimitFilter extends OncePerRequestFilter {
    private final Cache<String, Bucket> buckets = Caffeine.newBuilder().maximumSize(100_000).expireAfterAccess(Duration.ofMinutes(10)).build();
    private final SecurityProperties props;

    public LoginRateLimitFilter(SecurityProperties props) {
        this.props = props;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        String ip = req.getRemoteAddr();
        String key;
        long limit;
        if ("POST".equals(req.getMethod()) && req.getRequestURI().equals("/api/v1/auth/login")) {
            key = "login:" + ip;
            limit = props.authRequestsPerMinute();
        } else {
            String session = cookie(req, AuthCookies.ACCESS);
            if (session != null) {
                key = "session:" + digest(session);
                limit = props.sessionRequestsPerMinute();
            } else {
                key = "ip:" + ip;
                limit = props.apiRequestsPerMinute();
            }
        }
        Bucket bucket = buckets.get(key, k -> bucket(limit));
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

    private static String cookie(HttpServletRequest req, String name) {
        Cookie[] cookies = req.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (name.equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank()) {
                return c.getValue();
            }
        }
        return null;
    }

    private static String digest(String value) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(h);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Bucket bucket(long perMinute) {
        return Bucket.builder()
                .addLimit(Bandwidth.builder().capacity(perMinute).refillGreedy(perMinute, Duration.ofMinutes(1)).build())
                .build();
    }
}
