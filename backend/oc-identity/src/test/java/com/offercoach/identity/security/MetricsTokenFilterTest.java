package com.offercoach.identity.security;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Prometheus 抓取鉴权：按解码后的 servletPath 判定，原始 URI 含编码/路径参数时直接拒绝。
 *
 * <p>核心回归场景：{@code /%61ctuator/prometheus} 解码后命中 {@code /actuator/prometheus} 的 permitAll，
 * 旧实现按原始 requestURI 精确比较会跳过令牌校验。</p>
 */
class MetricsTokenFilterTest {

    private static final String TOKEN = "test-metrics-token";
    private static final String METRICS_PATH = "/actuator/prometheus";

    @Test
    void passesNonMetricsPathWithoutToken() throws Exception {
        MetricsTokenFilter filter = new MetricsTokenFilter(TOKEN);
        MockHttpServletRequest request = request("/api/v1/plans", "/api/v1/plans");
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(HttpServletResponse.SC_OK);
    }

    @Test
    void rejectsMetricsPathWithoutToken() throws Exception {
        MetricsTokenFilter filter = new MetricsTokenFilter(TOKEN);
        MockHttpServletRequest request = request(METRICS_PATH, METRICS_PATH);
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(HttpServletResponse.SC_UNAUTHORIZED);
    }

    @Test
    void rejectsMetricsPathWithWrongToken() throws Exception {
        MetricsTokenFilter filter = new MetricsTokenFilter(TOKEN);
        MockHttpServletRequest request = request(METRICS_PATH, METRICS_PATH);
        request.addHeader("Authorization", "Bearer wrong-token");
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(HttpServletResponse.SC_UNAUTHORIZED);
    }

    @Test
    void passesMetricsPathWithValidToken() throws Exception {
        MetricsTokenFilter filter = new MetricsTokenFilter(TOKEN);
        MockHttpServletRequest request = request(METRICS_PATH, METRICS_PATH);
        request.addHeader("Authorization", "Bearer " + TOKEN);
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(HttpServletResponse.SC_OK);
    }

    @Test
    void rejectsPercentEncodedRawUriOnMetricsRoute() throws Exception {
        // 容器解码后 servletPath 为 /actuator/prometheus，但原始 URI 仍是 /%61ctuator/prometheus
        MetricsTokenFilter filter = new MetricsTokenFilter(TOKEN);
        MockHttpServletRequest request = request(METRICS_PATH, "/%61ctuator/prometheus");
        request.addHeader("Authorization", "Bearer " + TOKEN);
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(HttpServletResponse.SC_BAD_REQUEST);
    }

    @Test
    void rejectsPathParameterOnMetricsRoute() throws Exception {
        MetricsTokenFilter filter = new MetricsTokenFilter(TOKEN);
        MockHttpServletRequest request = request(METRICS_PATH, "/actuator;/prometheus");
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(HttpServletResponse.SC_BAD_REQUEST);
    }

    @Test
    void treatsEmptyServletPathAsNonMetrics() throws Exception {
        MetricsTokenFilter filter = new MetricsTokenFilter(TOKEN);
        MockHttpServletRequest request = request("", METRICS_PATH);
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        // 不退回原始 URI 判定：交给容器/安全链处理
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void allowsMetricsPathWhenTokenNotConfigured() throws Exception {
        // 本地默认未配置令牌时保持可抓取；prod 由 ProductionSafetyValidator 强制要求 METRICS_TOKEN 非空
        MetricsTokenFilter filter = new MetricsTokenFilter("");
        MockHttpServletRequest request = request(METRICS_PATH, METRICS_PATH);
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(HttpServletResponse.SC_OK);
    }

    private static MockHttpServletRequest request(String servletPath, String requestUri) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", requestUri);
        request.setServletPath(servletPath);
        return request;
    }
}
