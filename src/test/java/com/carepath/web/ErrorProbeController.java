package com.carepath.web;

import com.carepath.security.RateLimitUnavailableException;
import com.carepath.tenant.TenantIsolationException;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Test-only endpoints that fail in every way the generic handlers cover. Every
 * method states its own authorization rule, as {@code AuthorizationCoverageTest}
 * requires of any controller on the classpath. Each throws (or provokes) an
 * error whose input or message carries a marker, so a test can prove the
 * response and the log never echo it.
 */
@RestController
@RequestMapping("/api/v1/error-probe")
public class ErrorProbeController {

    public record ProbeRequest(
            @Pattern(regexp = "[a-z]+", message = "must be lowercase letters") @Size(max = 10) String name,
            Integer count) {
    }

    @PostMapping("/validate")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> validate(@Valid @RequestBody ProbeRequest request) {
        return ResponseEntity.ok().build();
    }

    @GetMapping("/typed")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> typed(@RequestParam("count") int count) {
        return ResponseEntity.ok().build();
    }

    @GetMapping("/required")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> required(@RequestParam("needed") String needed) {
        return ResponseEntity.ok().build();
    }

    @GetMapping("/boom")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> boom(@RequestParam("detail") String detail) {
        throw new IllegalStateException("exploded national_id=" + detail,
                new IllegalArgumentException("cause " + detail));
    }

    @GetMapping("/tenant")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> tenant(@RequestParam("detail") String detail) {
        throw new TenantIsolationException("no tenant bound for " + detail);
    }

    @GetMapping("/rate-limit")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> rateLimit() {
        throw new RateLimitUnavailableException();
    }

    @GetMapping("/denied")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> denied(@RequestParam("detail") String detail) {
        throw new AccessDeniedException("denied " + detail);
    }

    @GetMapping("/integrity")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> integrity(@RequestParam("detail") String detail) {
        throw new DataIntegrityViolationException("duplicate key (national_id)=(" + detail + ")",
                new RuntimeException("Key (full_name)=(" + detail + ") already exists"));
    }
}
