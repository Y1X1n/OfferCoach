package com.offercoach.admin.config;

import com.offercoach.identity.security.ClientIpResolver;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 可选管理端 IP 白名单；配置 oc.admin.allowed-ips 后仅允许列表内客户端访问 /api/v1/admin/**。
 *
 * <p>路径判定使用容器解码后的 {@code servletPath}（与 {@code InternalTokenFilter} 一致），
 * 而不是原始 {@code requestURI}：后者保留百分号编码，{@code /api/v1/%61dmin/...} 会绕过原始 URI 前缀匹配，
 * 而 Spring MVC 仍会按解码后的路径命中管理端接口。命中管理端前缀但原始 URI 仍含编码或路径参数
 * （{@code %}、{@code ;}）的请求一律拒绝，作为第二道拦截。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class AdminIpAllowlistFilter extends OncePerRequestFilter {

    private static final String ADMIN_PREFIX = "/api/v1/admin";
    private static final String ILLEGAL_PATH_BODY = "{\"code\":\"VALIDATION_FAILED\",\"message\":\"非法请求路径\"}";

    private final AdminProperties properties;
    private final ClientIpResolver clientIpResolver;

    public AdminIpAllowlistFilter(AdminProperties properties, ClientIpResolver clientIpResolver) {
        this.properties = properties;
        this.clientIpResolver = clientIpResolver;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String path = decodedPath(request);
        if (!path.startsWith(ADMIN_PREFIX)) {
            filterChain.doFilter(request, response);
            return;
        }
        String rawUri = request.getRequestURI();
        if (rawUri != null && (rawUri.indexOf('%') >= 0 || rawUri.indexOf(';') >= 0)) {
            writeJson(response, HttpServletResponse.SC_BAD_REQUEST, ILLEGAL_PATH_BODY);
            return;
        }
        List<String> allowed = properties.getAllowedIps();
        if (allowed.isEmpty()) {
            filterChain.doFilter(request, response);
            return;
        }
        String clientIp = clientIpResolver.resolve(request);
        if (allowed.stream().anyMatch(ip -> ip != null && ip.trim().equals(clientIp))) {
            filterChain.doFilter(request, response);
            return;
        }
        writeJson(response, HttpServletResponse.SC_FORBIDDEN, "{\"code\":\"FORBIDDEN\",\"message\":\"管理端访问受限\"}");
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
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(body);
    }
}
