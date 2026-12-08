package com.carepath.security;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.web.util.UrlPathHelper;

/**
 * The path a request is routed on, for filters that pick routes by exact path.
 *
 * <p>Spring MVC and Spring Security both match on the <em>decoded</em> path within
 * the application, so {@code /api/v1/auth/%6Cogin} reaches the login controller.
 * A filter that looked up the raw {@code getRequestURI()} would not recognise that
 * request as a login, and percent-encoding one letter would walk past it. Every
 * path-keyed security filter therefore looks routes up through this, never
 * through the raw URI.
 *
 * <p>Decoding cannot produce a different route than the one Spring takes: the
 * firewall in front of the chains already refuses the encodings that could change
 * how a path splits ({@code %2F}, {@code %25}, {@code %2E}, {@code %3B} and the
 * like), so what is left decodes to the same segments Spring matches.
 */
final class RoutedPath {

    private RoutedPath() {
    }

    static String of(HttpServletRequest request) {
        return UrlPathHelper.defaultInstance.getPathWithinApplication(request);
    }
}
