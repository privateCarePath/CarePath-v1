package com.carepath.security;

import java.util.List;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.security.web.util.matcher.IpAddressMatcher;

/**
 * The client address used to key per-IP rate limits — only ever an address the
 * client cannot choose (audit finding L1).
 *
 * <p>By default that is the connection's remote address. Behind the reverse proxy,
 * Tomcat's RemoteIpValve has already replaced it with the {@code X-Forwarded-For}
 * value the proxy wrote — and only for connections from a trusted internal proxy
 * ({@code server.tomcat.remoteip.internal-proxies}).
 *
 * <p><b>Behind Cloudflare</b> that address is a Cloudflare edge server: every
 * visitor routed through the same edge would share one bucket. With
 * {@code carepath.security.cloudflare.enabled}, a request whose connection comes
 * from one of Cloudflare's published ranges is keyed on {@code CF-Connecting-IP}
 * instead — the visitor address Cloudflare itself writes, overwriting any value
 * the visitor sent. From any other address the header is ignored, so a client
 * that reaches the origin directly cannot pick its own key by sending it. A value
 * that is not an IP literal is ignored too.
 */
public class ClientAddressResolver {

    /** The header Cloudflare sets to the visitor's address. */
    static final String CF_CONNECTING_IP = "CF-Connecting-IP";

    private static final Pattern IPV4 =
            Pattern.compile("(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");
    private static final Pattern IPV6 = Pattern.compile("[0-9A-Fa-f:.]{2,45}");

    private final boolean cloudflareEnabled;
    private final List<IpAddressMatcher> cloudflareRanges;

    /** No proxy-specific handling: the remote address, always. */
    public ClientAddressResolver() {
        this(false, List.of());
    }

    public ClientAddressResolver(boolean cloudflareEnabled, List<String> cloudflareRanges) {
        this.cloudflareEnabled = cloudflareEnabled;
        this.cloudflareRanges = cloudflareRanges == null ? List.of()
                : cloudflareRanges.stream()
                        .map(String::trim)
                        .filter(range -> !range.isEmpty())
                        .map(IpAddressMatcher::new)
                        .toList();
    }

    public String clientAddress(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        if (!cloudflareEnabled || remote == null || !fromCloudflare(remote)) {
            return remote;
        }
        String visitor = request.getHeader(CF_CONNECTING_IP);
        return isIpLiteral(visitor) ? visitor.trim() : remote;
    }

    private boolean fromCloudflare(String remote) {
        for (IpAddressMatcher range : cloudflareRanges) {
            try {
                if (range.matches(remote)) {
                    return true;
                }
            } catch (IllegalArgumentException notAnAddress) {
                return false;
            }
        }
        return false;
    }

    /**
     * Whether {@code value} is a literal IPv4 or IPv6 address. Checked by pattern,
     * never by resolving it: handing a header value to a resolver would turn it into
     * a DNS lookup of whatever name the sender chose.
     */
    static boolean isIpLiteral(String value) {
        if (value == null) {
            return false;
        }
        String candidate = value.trim();
        if (IPV4.matcher(candidate).matches()) {
            return true;
        }
        if (!candidate.contains(":") || !IPV6.matcher(candidate).matches()) {
            return false;
        }
        try {
            // Only reached for a string of hex digits, colons and dots containing a
            // colon, which the JDK parses as an IPv6 literal — no name lookup.
            return java.net.InetAddress.getByName(candidate) instanceof java.net.Inet6Address;
        } catch (java.net.UnknownHostException malformed) {
            return false;
        }
    }
}
