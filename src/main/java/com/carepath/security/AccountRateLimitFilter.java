package com.carepath.security;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Rate limits the public auth routes by the account the body names, after {@link TurnstileFilter}.
 * Anyone can name anyone's email, so a request that failed the robot check must not spend that
 * person's allowance: three an hour would otherwise keep them from resetting their password.
 */
public class AccountRateLimitFilter extends RateLimitFilter {

    public AccountRateLimitFilter(RateLimitPolicy policy, ObjectMapper objectMapper) {
        super(policy, objectMapper);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        RateLimitPolicy.Route route = policy.routeFor(request);
        if (route == null || !route.needsBody()
                || allowed(response, () -> policy.consumeAccount(route, request, (JsonNode) request.getAttribute(BODY)))) {
            filterChain.doFilter(request, response);
        }
    }
}
