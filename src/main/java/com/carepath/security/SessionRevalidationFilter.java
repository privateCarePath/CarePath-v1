package com.carepath.security;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.carepath.service.DomainError;
import com.carepath.web.dto.ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Refuses a bearer token whose claims no longer hold (A1 carry: a revoke or a
 * deactivation bites on the next request, not at token expiry). Runs right after
 * {@link JwtAuthenticationFilter} in the staff and platform chains, built inline
 * like it. Only {@link BearerTokenAuthentication}s are checked: their claims are
 * the ones that can be stale.
 */
public class SessionRevalidationFilter extends OncePerRequestFilter {

    private final SessionRevalidator revalidator;
    private final ObjectMapper objectMapper;

    public SessionRevalidationFilter(SessionRevalidator revalidator, ObjectMapper objectMapper) {
        this.revalidator = revalidator;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof BearerTokenAuthentication && !revalidator.stillValid(authentication.getPrincipal())) {
            SecurityContextHolder.clearContext();
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(response.getOutputStream(), ErrorResponse.withCode(
                    HttpStatus.UNAUTHORIZED.value(), HttpStatus.UNAUTHORIZED.getReasonPhrase(),
                    DomainError.SESSION_REVOKED.message(), DomainError.SESSION_REVOKED.name()));
            return;
        }
        filterChain.doFilter(request, response);
    }
}
