package com.offercoach.ai.tools.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * 抓取 URL 校验：协议、凭据、本机/私网/云元数据字面量地址（含非标准 IPv4/IPv6 写法与尾点主机名）。
 */
class FetchUrlRulesTest {

    @Test
    void acceptsOrdinaryHttpsUrl() {
        assertThat(FetchUrlRules.requireValid(" https://jobs.example.com/a/1?x=1 "))
                .isEqualTo("https://jobs.example.com/a/1?x=1");
    }

    @Test
    void rejectsNonHttpSchemesAndMissingHost() {
        assertThatThrownBy(() -> FetchUrlRules.requireValid("ftp://example.com/a"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FetchUrlRules.requireValid("file:///etc/passwd"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FetchUrlRules.requireValid("https://")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FetchUrlRules.requireValid("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FetchUrlRules.requireValid(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsEmbeddedCredentials() {
        assertThatThrownBy(() -> FetchUrlRules.requireValid("https://user:pass@example.com/a"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsLoopbackPrivateAndMetadataLiterals() {
        for (String host : new String[] {
            "localhost",
            "localhost.",
            "app.localhost",
            "app.localhost.",
            "127.0.0.1",
            "127.0.0.2",
            "0.0.0.0",
            "10.1.2.3",
            "172.16.0.1",
            "172.31.255.255",
            "192.168.1.1",
            "169.254.169.254",
            "100.64.0.1",
            "192.0.2.10",
            "198.18.0.1",
            "224.0.0.1",
            "metadata.google.internal",
            "metadata.google.internal."
        }) {
            assertThatThrownBy(() -> FetchUrlRules.requireValid("https://" + host + "/jd"))
                    .as(host + " 应被拒绝")
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsNonCanonicalIpv4LiteralForms() {
        // 非标准 IPv4 字面量（省略段、十进制整数、八进制、十六进制）都必须解析后拒绝，不能逃过检测
        for (String host : new String[] {
            "127.1",
            "2130706433",
            "0177.0.0.1",
            "0x7f.0.0.1",
            "0x7f000001",
            "127.0.1",
            "017700000001",
            "0x7g.0.0.1",
            "127.0.0.1.."
        }) {
            assertThat(FetchUrlRules.isNonPublicLiteral(host))
                    .as(host + " 应按字面量被拒绝")
                    .isTrue();
        }
        assertThatThrownBy(() -> FetchUrlRules.requireValid("https://2130706433/jd"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FetchUrlRules.requireValid("https://0177.0.0.1/jd"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FetchUrlRules.requireValid("https://127.1/jd"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FetchUrlRules.requireValid("https://0x7f.0.0.1/jd"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsIpv6LoopbackLinkLocalAndUniqueLocal() {
        for (String host : new String[] {"[::1]", "[fe80::1]", "[fc00::1]", "[fd12:3456::1]", "[::]"}) {
            assertThatThrownBy(() -> FetchUrlRules.requireValid("https://" + host + "/jd"))
                    .as(host + " 应被拒绝")
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsIpv4MappedIpv6Loopback() {
        // ::ffff:127.0.0.1 与 ::ffff:7f00:1 指向同一个回环地址，必须一并拦住；
        // 完整写法 0:0:0:0:0:ffff:... 与 IPv4 兼容写法 ::127.0.0.1 也不能漏网。
        for (String host : new String[] {
            "[::ffff:127.0.0.1]",
            "[::ffff:7f00:1]",
            "[0:0:0:0:0:ffff:127.0.0.1]",
            "[0:0:0:0:0:ffff:7f00:1]",
            "[::127.0.0.1]"
        }) {
            assertThatThrownBy(() -> FetchUrlRules.requireValid("https://" + host + "/jd"))
                    .as(host + " 应被拒绝")
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(FetchUrlRules.isNonPublicLiteral("0:0:0:0:0:ffff:127.0.0.1")).isTrue();
        assertThat(FetchUrlRules.isNonPublicLiteral("0:0:0:0:0:ffff:7f00:1")).isTrue();
        assertThat(FetchUrlRules.isNonPublicLiteral("::127.0.0.1")).isTrue();
    }

    @Test
    void allowsPublicIpv4AndOrdinaryHosts() {
        assertThat(FetchUrlRules.requireValid("https://8.8.8.8/jd")).startsWith("https://8.8.8.8");
        assertThat(FetchUrlRules.requireValid("https://jobs.example.com/jd")).startsWith("https://jobs.example.com");
        assertThat(FetchUrlRules.requireValid("https://172.32.0.1/jd")).startsWith("https://172.32.0.1");
        assertThat(FetchUrlRules.requireValid("https://[2001:4860:4860::8888]/jd"))
                .startsWith("https://[2001:4860:4860::8888]");
        assertThat(FetchUrlRules.requireValid("https://cafe.be/jd")).startsWith("https://cafe.be");
        assertThat(FetchUrlRules.requireValid("https://123.example.com/jd")).startsWith("https://123.example.com");
    }
}
