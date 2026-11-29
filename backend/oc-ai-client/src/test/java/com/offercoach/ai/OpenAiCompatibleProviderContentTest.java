package com.offercoach.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 空正文必须按上游失败处理：推理模型把输出预算花在 reasoning 上时，
 * 上游仍返回 200，但正文为空；若当成功，管理端探活会误报可用、业务会落空反馈。
 */
class OpenAiCompatibleProviderContentTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void blankContentFailsAndTripsBreaker() throws Exception {
        JsonNode root = mapper.readTree(
                """
                {"choices":[{"message":{"content":"","reasoning_content":"想了很久"},
                 "finish_reason":"length"}]}
                """);
        AiProperties properties = new AiProperties();
        properties.setBreakerFailureThreshold(1);
        properties.setBreakerOpenDuration(Duration.ofSeconds(30));
        AiCallGuard guard = new AiCallGuard(properties);

        try (AiCallGuard.Permit permit = guard.acquire()) {
            AiUnavailableException exception = assertThrows(
                    AiUnavailableException.class, () -> OpenAiCompatibleProvider.requireContent(root, permit));
            assertTrue(exception.getMessage().contains("finish_reason=length"));
            assertTrue(exception.getMessage().contains("max-tokens"));
        }

        assertTrue(guard.isOpen(), "空正文应计入连续失败并触发熔断");
    }

    @Test
    void nonBlankContentIsReturnedWithoutFailure() throws Exception {
        JsonNode root = mapper.readTree(
                """
                {"choices":[{"message":{"content":"{\\"ok\\":true}"},"finish_reason":"stop"}]}
                """);
        AiProperties properties = new AiProperties();
        properties.setBreakerFailureThreshold(1);
        AiCallGuard guard = new AiCallGuard(properties);

        try (AiCallGuard.Permit permit = guard.acquire()) {
            assertEquals("{\"ok\":true}", OpenAiCompatibleProvider.requireContent(root, permit));
            permit.success();
        }

        assertFalse(guard.isOpen());
    }
}
