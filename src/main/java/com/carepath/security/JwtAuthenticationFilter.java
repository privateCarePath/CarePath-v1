package com.carepath.security;

import java.io.IOException;
import java.util.List;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import io.jsonwebtoken.JwtException;

import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Verifies the {@code Authorization: Bearer} token and installs its principal.
 * One instance per chain, built inline in {@link SecurityConfig} (a Filter bean
 * would also be auto-registered as a servlet filter and run twice).
 *
 * <p><strong>Change from legacy:</strong> legacy accepted any realm on any chain
 * and left the chain's role rule to refuse it (403). Each instance now names the
 * one realm its chain admits; any other realm, like any token that fails
 * verification, is 401 through the entry point and installs nothing.
 *
 * <p>No header, or a non-Bearer header: the request continues unauthenticated.
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String HEADER = "Authorization";
    private static final String PREFIX = "Bearer ";

    private final JwtService jwtService;
    private final AuthenticationEntryPoint entryPoint;
    private final JwtService.Realm expected;

    public JwtAuthenticationFilter(JwtService jwtService, AuthenticationEntryPoint entryPoint, JwtService.Realm expected) {
        this.jwtService = jwtService;
        this.entryPoint = entryPoint;
        this.expected = expected;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String header = request.getHeader(HEADER);
        if (header == null || !header.startsWith(PREFIX)) {
            filterChain.doFilter(request, response);
            return;
        }
        ParsedToken parsed;
        try {
            parsed = jwtService.parse(header.substring(PREFIX.length()).trim());
            if (parsed.realm() != expected) {
                throw new IllegalArgumentException("Token realm not admitted on this chain");
            }
        } catch (JwtException | IllegalArgumentException ex) {
            SecurityContextHolder.clearContext();
            // The cause's message is not passed on: it can quote token content.
            entryPoint.commence(request, response, new BadCredentialsException("Invalid or expired token"));
            return;
        }
        Object principal;
        List<String> authorities;
        switch (parsed) {
            case ParsedToken.Staff staff -> {
                principal = staff.user();
                authorities = staff.user().authorities();
            }
            case ParsedToken.Platform platform -> {
                principal = platform.admin();
                authorities = platform.admin().authorities();
            }
            case ParsedToken.Patient patient -> {
                principal = patient.patient();
                authorities = patient.patient().authorities();
            }
        }
        var authentication = new BearerTokenAuthentication(principal,
                authorities.stream().map(SimpleGrantedAuthority::new).toList());
        SecurityContextHolder.getContext().setAuthentication(authentication);
        filterChain.doFilter(request, response);
    }
}
