package eg.wmsolutions.hospital.security;

import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/** Access token for every API call; refresh token only sent to the auth endpoints. Both HttpOnly, SameSite=Strict. */
@Component
public class AuthCookies {
    public static final String ACCESS = "cp_at";
    public static final String REFRESH = "cp_rt";
    private static final String REFRESH_PATH = "/api/v1/auth";

    private final SecurityProperties props;

    public AuthCookies(SecurityProperties props) {
        this.props = props;
    }

    public void write(HttpServletResponse res, String access, String refresh) {
        res.addHeader(HttpHeaders.SET_COOKIE, cookie(ACCESS, access, "/", props.accessTokenTtl()).toString());
        res.addHeader(HttpHeaders.SET_COOKIE, cookie(REFRESH, refresh, REFRESH_PATH, props.refreshTokenTtl()).toString());
    }

    public void clear(HttpServletResponse res) {
        res.addHeader(HttpHeaders.SET_COOKIE, cookie(ACCESS, "", "/", Duration.ZERO).toString());
        res.addHeader(HttpHeaders.SET_COOKIE, cookie(REFRESH, "", REFRESH_PATH, Duration.ZERO).toString());
    }

    private ResponseCookie cookie(String name, String value, String path, Duration maxAge) {
        return ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(props.secureCookies())
                .sameSite("Strict")
                .path(path)
                .maxAge(maxAge)
                .build();
    }
}
