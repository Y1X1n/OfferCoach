package com.offercoach.identity.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 可选 Prometheus 抓取鉴权：配置 oc.metrics-token 后要求 Authorization: Bearer <token>。
 *
 * <p>路径判定使用容器解码后的 {@code servletPath}（与 {@link InternalTokenFilter} 一致），
 * 而不是原始 {@code requestURI}：后者保留百分号编码，{@code /%61ctuator/prometheus} 这类写法会逃过
 * 原始 URI 精确匹配，解码后却仍命中安全链对 /actuator/prometheus 的 permitAll。
 * 命中指标路径但原始 URI 仍含编码或路径参数（{@code %}、{@code ;}）的请求一律拒绝，作为第二道拦截。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 15)
public class MetricsTokenFilter extends OncePerRequestFilter {

    private static final String METRICS_PATH = "/actuator/prometheus";
    private static final String ILLEGAL_PATH_BODY = "{\"code\":\"VALIDATION_FAILED\",\"message\":\"非法请求路径\"}";

    private final String metricsToken;

    public MetricsTokenFilter(@Value("${oc.metrics-token:}") String metricsToken) {
        this.metricsToken = metricsToken == null ? "" : metricsToken.trim();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String path = decodedPath(request);
        if (!METRICS_PATH.equals(path)) {
            filterChain.doFilter(request, response);
            return;
        }
        String rawUri = request.getRequestURI();
        if (rawUri != null && (rawUri.indexOf('%') >= 0 || rawUri.indexOf(';') >= 0)) {
            writeJson(response, HttpServletResponse.SC_BAD_REQUEST, ILLEGAL_PATH_BODY);
            return;
        }
        if (metricsToken.isBlank()) {
            filterChain.doFilter(request, response);
            return;
        }
        String authorization = request.getHeader("Authorization");
        String provided = authorization != null && authorization.startsWith("Bearer ")
                ? authorization.substring("Bearer ".length()).trim()
                : "";
        if (!MessageDigest.isEqual(
                metricsToken.getBytes(StandardCharsets.UTF_8), provided.getBytes(StandardCharsets.UTF_8))) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        filterChain.doFilter(request, response);
    }

    /**
     * 容器解码后的请求路径；servletPath 通常已是解码结果，非根映射的 servlet 还需拼上 pathInfo。
     * 两者都为空时返回空串，避免退回原始 URI 而重新引入编码绕过。
     */
    static String decodedPath(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        String pathInfo = request.getPathInfo();
        if (pathInfo != null && !pathInfo.isEmpty()) {
            return servletPath + pathInfo;
        }
        return servletPath == null ? "" : servletPath;
    }

    private static void writeJson(HttpServletResponse response, int status, String body) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(body);
    }
}
