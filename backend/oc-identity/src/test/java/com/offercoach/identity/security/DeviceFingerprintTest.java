package com.offercoach.identity.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.offercoach.identity.config.AuthProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * 设备指纹回退地址必须走 ClientIpResolver：经可信代理时用真实客户端 IP，而不是 Nginx 容器 IP。
 */
class DeviceFingerprintTest {

    @Test
    void fallbackUsesResolvedClientIpBehindTrustedProxy() {
        DeviceFingerprint fingerprint = fingerprint("proxy-secret");

        String first = fingerprint.hash(request("203.0.113.7"));
        String second = fingerprint.hash(request("203.0.113.8"));

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void fallbackIgnoresProxyHeadersWithoutSecret() {
        DeviceFingerprint fingerprint = fingerprint("");

        String first = fingerprint.hash(request("203.0.113.7"));
        String second = fingerprint.hash(request("203.0.113.8"));

        assertThat(first).isEqualTo(second);
    }

    @Test
    void prefersDeviceIdOverAddress() {
        DeviceFingerprint fingerprint = fingerprint("proxy-secret");
        MockHttpServletRequest request = request("203.0.113.7");
        request.addHeader("X-Device-Id", "device-1");
        MockHttpServletRequest other = request("203.0.113.8");
        other.addHeader("X-Device-Id", "device-1");

        assertThat(fingerprint.hash(request)).isEqualTo(fingerprint.hash(other));
    }

    private static DeviceFingerprint fingerprint(String proxySecret) {
        AuthProperties properties = new AuthProperties();
        properties.setDeviceSalt("test-salt");
        properties.setProxySecret(proxySecret);
        return new DeviceFingerprint(properties, new ClientIpResolver(properties));
    }

    private static MockHttpServletRequest request(String realIp) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("172.18.0.5");
        request.addHeader("User-Agent", "test-agent");
        request.addHeader(ClientIpResolver.PROXY_SECRET_HEADER, "proxy-secret");
        request.addHeader("X-Real-IP", realIp);
        return request;
    }
}
