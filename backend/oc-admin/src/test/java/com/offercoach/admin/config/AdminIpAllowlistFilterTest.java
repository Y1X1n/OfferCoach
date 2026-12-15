package com.offercoach.admin.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.offercoach.identity.config.AuthProperties;
import com.offercoach.identity.security.ClientIpResolver;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 管理端 IP 白名单：按解码后的 servletPath 判定，原始 URI 含编码/路径参数时直接拒绝。
 */
class AdminIpAllowlistFilterTest {

    private AdminProperties properties;
    private AdminIpAllowlistFilter filter;

    @BeforeEach
    void setUp() {
        properties = new AdminProperties();
        properties.setAllowedIps(List.of("203.0.113.7"));
        filter = new AdminIpAllowlistFilter(properties, new ClientIpResolver(new AuthProperties()));
    }

    @Test
    void passesAdminPathForAllowedIp() throws Exception {
        MockHttpServletRequest request = request("/api/v1/admin/users", "/api/v1/admin/users", "203.0.113.7");
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(HttpServletResponse.SC_OK);
    }

    @Test
    void blocksAdminPathForUnlistedIp() throws Exception {
        MockHttpServletRequest request = request("/api/v1/admin/users", "/api/v1/admin/users", "198.51.100.9");
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(HttpServletResponse.SC_FORBIDDEN);
        assertThat(response.getContentAsString()).contains("FORBIDDEN");
    }

    @Test
    void passesEverythingWhenAllowlistEmpty() throws Exception {
        properties.setAllowedIps(List.of());
        MockHttpServletRequest request = request("/api/v1/admin/users", "/api/v1/admin/users", "198.51.100.9");
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(HttpServletResponse.SC_OK);
    }

    @Test
    void passesNonAdminPathWithoutAllowlistCheck() throws Exception {
        MockHttpServletRequest request = request("/api/v1/auth/login", "/api/v1/auth/login", "198.51.100.9");
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void rejectsPercentEncodedAdminPath() throws Exception {
        // 容器解码后 servletPath 为 /api/v1/admin/users，原始 URI 仍含编码，白名单不能就此跳过
        MockHttpServletRequest request = request("/api/v1/admin/users", "/api/v1/%61dmin/users", "203.0.113.7");
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(HttpServletResponse.SC_BAD_REQUEST);
    }

    @Test
    void rejectsPathParameterOnAdminPath() throws Exception {
        MockHttpServletRequest request = request("/api/v1/admin/users", "/api/v1/admin;/users", "203.0.113.7");
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(HttpServletResponse.SC_BAD_REQUEST);
    }

    private static MockHttpServletRequest request(String servletPath, String requestUri, String remoteAddr) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", requestUri);
        request.setServletPath(servletPath);
        request.setRemoteAddr(remoteAddr);
        return request;
    }
}
