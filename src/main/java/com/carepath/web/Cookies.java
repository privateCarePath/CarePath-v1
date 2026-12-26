package com.carepath.web;

import jakarta.servlet.http.Cookie;

/**
 * The text of a cookie as the browser sent it. A controller asks for the {@link Cookie}, not for a String: Spring
 * decodes a String first, and fails on a broken "%" code before the controller can refuse it. Our sign-in cookies hold
 * nothing that needs decoding.
 */
final class Cookies {

    private Cookies() {
    }

    static String value(Cookie sent) {
        return sent == null ? null : sent.getValue();
    }
}
