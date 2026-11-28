package com.carepath.support;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import com.carepath.security.ClientAddressResolver;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Records what {@link ClientAddressResolver} returns for each request, from the
 * first servlet filter in the chain (so after Tomcat's RemoteIpValve, before
 * anything else). Import it into an IT to observe the resolved address over real HTTP.
 */
@TestConfiguration
public class ResolvedAddressCapture {

    public static final AtomicReference<String> RESOLVED = new AtomicReference<>();

    @Bean
    FilterRegistrationBean<OncePerRequestFilter> captureResolvedAddress(ClientAddressResolver resolver) {
        FilterRegistrationBean<OncePerRequestFilter> registration = new FilterRegistrationBean<>(
                new OncePerRequestFilter() {
                    @Override
                    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                            FilterChain chain) throws ServletException, IOException {
                        RESOLVED.set(resolver.clientAddress(request));
                        chain.doFilter(request, response);
                    }
                });
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
