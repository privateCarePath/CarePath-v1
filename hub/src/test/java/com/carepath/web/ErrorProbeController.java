package com.carepath.web;

import com.carepath.security.RateLimitUnavailableException;
import com.carepath.tenant.TenantIsolationException;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.server.ResponseStatusException;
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
            Integer count,
            @Size(max = 3, message = "value ${validatedValue} is too long") String tag) {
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

    @GetMapping("/header")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> header(@RequestHeader("X-Count") Integer count) {
        return ResponseEntity.ok().build();
    }

    @GetMapping("/item/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> item(@PathVariable("id") Long id) {
        return ResponseEntity.ok().build();
    }

    /** Method validation of a plain request parameter: HandlerMethodValidationException. */
    @GetMapping("/short")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> shortParam(@RequestParam("q") @Size(max = 3,
            message = "value ${validatedValue} is too long") String q) {
        return ResponseEntity.ok().build();
    }

    @GetMapping(value = "/json-only", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> jsonOnly() {
        return ResponseEntity.ok().build();
    }

    @GetMapping("/status")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> status(@RequestParam("detail") String detail) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, "reason " + detail);
    }

    @GetMapping("/auth")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> auth(@RequestParam("detail") String detail) {
        throw new BadCredentialsException("bad " + detail);
    }
}
