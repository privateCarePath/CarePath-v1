package com.carepath.security;

import java.util.Collection;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;

/**
 * An authentication built from a verified bearer token by
 * {@link JwtAuthenticationFilter}. Its claims were true when the token was issued
 * and may be stale now, so {@link SessionRevalidationFilter} re-checks exactly
 * these, and nothing else.
 */
public class BearerTokenAuthentication extends UsernamePasswordAuthenticationToken {

    public BearerTokenAuthentication(Object principal, Collection<? extends GrantedAuthority> authorities) {
        super(principal, null, authorities);
    }
}
