package eg.wmsolutions.hospital.identity.web;

import eg.wmsolutions.hospital.identity.AuthService;
import eg.wmsolutions.hospital.identity.InvalidCredentialsException;
import eg.wmsolutions.hospital.identity.TokenService;
import eg.wmsolutions.hospital.security.AuthCookies;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService auth;
    private final TokenService tokens;
    private final AuthCookies cookies;

    public AuthController(AuthService auth, TokenService tokens, AuthCookies cookies) {
        this.auth = auth;
        this.tokens = tokens;
        this.cookies = cookies;
    }

    /** First call of the SPA: sets the XSRF-TOKEN cookie. */
    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of("headerName", token.getHeaderName());
    }

    @PostMapping("/login")
    public ResponseEntity<Void> login(@Valid @RequestBody AuthDtos.LoginRequest body, HttpServletRequest req, HttpServletResponse res) {
        var result = auth.login(body.username(), body.password(), body.department(), req.getRemoteAddr());
        cookies.write(res, result.tokens().accessToken(), result.tokens().refreshToken());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/refresh")
    public ResponseEntity<Void> refresh(@CookieValue(name = AuthCookies.REFRESH, required = false) String refresh, HttpServletResponse res) {
        if (refresh == null || refresh.isBlank()) {
            throw new InvalidCredentialsException();
        }
        var issued = tokens.rotate(refresh);
        cookies.write(res, issued.accessToken(), issued.refreshToken());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@CookieValue(name = AuthCookies.REFRESH, required = false) String refresh, HttpServletResponse res) {
        if (refresh != null && !refresh.isBlank()) {
            tokens.revoke(refresh);
        }
        cookies.clear(res);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password/setup")
    public ResponseEntity<Void> setupPassword(@Valid @RequestBody AuthDtos.PasswordSetupRequest body, HttpServletRequest req) {
        auth.setPassword(body.token(), body.newPassword(), req.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }
}
