package com.carepath.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Which address keys the per-IP rate limits, with and without Cloudflare in front
 * (audit finding L1). The rule: a client can never choose its own key.
 */
class ClientAddressResolverTest {

    private static final String CLOUDFLARE_EDGE = "172.70.1.20";        // in 172.64.0.0/13
    private static final String CLOUDFLARE_EDGE_V6 = "2606:4700:10::ac43:1"; // in 2606:4700::/32
    private static final String VISITOR = "198.51.100.77";

    private final ClientAddressResolver plain = new ClientAddressResolver();
    private final ClientAddressResolver behindCloudflare = new ClientAddressResolver(true,
            new CarePathSecurityProperties().getCloudflare().getIpRanges());

    @Test
    void withoutCloudflare_theHeaderIsIgnored_evenFromACloudflareAddress() {
        assertThat(plain.clientAddress(request(CLOUDFLARE_EDGE, VISITOR))).isEqualTo(CLOUDFLARE_EDGE);
    }

    @Test
    void behindCloudflare_aRequestFromItsEdge_isKeyedOnTheVisitor() {
        assertThat(behindCloudflare.clientAddress(request(CLOUDFLARE_EDGE, VISITOR))).isEqualTo(VISITOR);
        assertThat(behindCloudflare.clientAddress(request(CLOUDFLARE_EDGE_V6, "2001:db8::42")))
                .isEqualTo("2001:db8::42");
    }

    @Test
    void behindCloudflare_aClientReachingTheOriginDirectly_cannotChooseItsKey() {
        assertThat(behindCloudflare.clientAddress(request("203.0.113.9", "1.2.3.4"))).isEqualTo("203.0.113.9");
    }

    @Test
    void behindCloudflare_aMissingOrNonAddressHeader_fallsBackToTheConnection() {
        assertThat(behindCloudflare.clientAddress(request(CLOUDFLARE_EDGE, null))).isEqualTo(CLOUDFLARE_EDGE);
        for (String junk : List.of("", "evil.example.com", "cafe", "1.2.3.4, 5.6.7.8", "999.1.1.1",
                "../../etc", "a".repeat(200))) {
            assertThat(behindCloudflare.clientAddress(request(CLOUDFLARE_EDGE, junk))).as(junk)
                    .isEqualTo(CLOUDFLARE_EDGE);
        }
    }

    @Test
    void aBlankRangeOverride_keepsTheBuiltInRanges() {
        CarePathSecurityProperties.Cloudflare cloudflare = new CarePathSecurityProperties().getCloudflare();
        int builtIn = cloudflare.getIpRanges().size();
        cloudflare.setIpRanges(List.of(""));
        assertThat(cloudflare.getIpRanges()).hasSize(builtIn);
        cloudflare.setIpRanges(List.of("10.9.0.0/16"));
        assertThat(cloudflare.getIpRanges()).containsExactly("10.9.0.0/16");
    }

    private static MockHttpServletRequest request(String remoteAddr, String cfConnectingIp) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/persons/preview");
        request.setRemoteAddr(remoteAddr);
        if (cfConnectingIp != null) {
            request.addHeader("CF-Connecting-IP", cfConnectingIp);
        }
        return request;
    }
}
