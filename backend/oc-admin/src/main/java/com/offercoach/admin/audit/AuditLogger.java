package com.offercoach.admin.audit;

import com.offercoach.common.trace.TraceContext;
import com.offercoach.identity.security.ClientIpResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * 管理端写操作审计；独立事务写入，序列化失败或写库失败只告警，不阻断主操作。
 */
@Component
public class AuditLogger {

    private static final Logger log = LoggerFactory.getLogger(AuditLogger.class);
    private static final String SYSTEM_IP = "system";
    private static final int MAX_IP_LENGTH = 64;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final ClientIpResolver clientIpResolver;

    public AuditLogger(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper, ClientIpResolver clientIpResolver) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.clientIpResolver = clientIpResolver;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void log(Long actorId, String action, String targetType, String targetId, Object before, Object after) {
        try {
            jdbcTemplate.update(
                    """
                    INSERT INTO admin_audit_log
                        (admin_user_id, action, target_type, target_id, before_json, after_json,
                         ip, request_id, created_at)
                    VALUES (?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, ?, now())
                    """,
                    actorId,
                    action,
                    targetType,
                    targetId,
                    toJson(before),
                    toJson(after),
                    currentIp(),
                    TraceContext.requestId());
        } catch (RuntimeException exception) {
            log.warn(
                    "审计日志写入失败：action={} reason={}", action, exception.getClass().getSimpleName());
        }
    }

    /**
     * 取客户端 IP；无请求上下文（定时任务/启动期）时落 system，保证列值非空且可区分来源。
     */
    private String currentIp() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttributes) {
            HttpServletRequest request = servletAttributes.getRequest();
            String resolved = clientIpResolver.resolve(request);
            if (resolved != null && !resolved.isBlank()) {
                return resolved.length() <= MAX_IP_LENGTH ? resolved : resolved.substring(0, MAX_IP_LENGTH);
            }
        }
        return SYSTEM_IP;
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            // Jackson 3 的序列化异常是 RuntimeException。原先靠 catch (Exception) 兜住的
            // 降级分支现在会被 catch (RuntimeException) 的 rethrow 抢走，整条审计记录都不落库。
            // 按类注释的契约处理：序列化失败只告警，行照写，前后镜像置 null。
            log.warn("审计日志序列化失败：reason={}", exception.getClass().getSimpleName());
            return null;
        }
    }
}
