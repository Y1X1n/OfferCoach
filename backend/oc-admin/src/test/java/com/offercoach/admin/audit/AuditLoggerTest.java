package com.offercoach.admin.audit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.offercoach.identity.config.AuthProperties;
import com.offercoach.identity.security.ClientIpResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.ObjectMapper;

/**
 * 审计日志：ip 列从请求上下文解析客户端 IP，无请求上下文时落 system。
 */
class AuditLoggerTest {

    private JdbcTemplate jdbcTemplate;
    private AuditLogger auditLogger;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        auditLogger =
                new AuditLogger(jdbcTemplate, mock(ObjectMapper.class), new ClientIpResolver(new AuthProperties()));
        RequestContextHolder.resetRequestAttributes();
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void writesClientIpFromRequestContext() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("203.0.113.7");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        auditLogger.log(7L, "AI_CONFIG_UPDATE", "AI_RUNTIME_CONFIG", "1", null, null);

        verify(jdbcTemplate)
                .update(
                        contains("INSERT INTO admin_audit_log"),
                        eq(7L),
                        eq("AI_CONFIG_UPDATE"),
                        eq("AI_RUNTIME_CONFIG"),
                        eq("1"),
                        isNull(),
                        isNull(),
                        eq("203.0.113.7"),
                        any());
    }

    @Test
    void writesSystemIpWithoutRequestContext() {
        auditLogger.log(7L, "AI_CONFIG_UPDATE", "AI_RUNTIME_CONFIG", "1", null, null);

        verify(jdbcTemplate)
                .update(
                        contains("INSERT INTO admin_audit_log"),
                        eq(7L),
                        eq("AI_CONFIG_UPDATE"),
                        eq("AI_RUNTIME_CONFIG"),
                        eq("1"),
                        isNull(),
                        isNull(),
                        eq("system"),
                        any());
    }
}
